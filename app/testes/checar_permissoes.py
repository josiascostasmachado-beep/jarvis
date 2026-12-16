#!/usr/bin/env python3
"""Confere se o manifesto declara as permissões que o código do Jarvis usa.

Lê as classes compiladas (build/classes), acha cada chamada a um método do Android e procura esse método
no annotations.zip do SDK (o mesmo arquivo que o Android Lint usa, com o @RequiresPermission de cada método).
Se o método pede uma permissão que não está no AndroidManifest.xml, o Android lança SecurityException quando
o app chama esse método; foi assim que o app passou a fechar ao abrir no PR 31 (ConnectivityManager.getAllNetworks
sem ACCESS_NETWORK_STATE). Nesse caso este script falha e o build fica vermelho.

Uso: checar_permissoes.py MANIFESTO PASTA_CLASSES ANDROID_JAR ANNOTATIONS_ZIP [--ignorar ARQUIVO]
  ANDROID_JAR e ANNOTATIONS_ZIP: $ANDROID_HOME/platforms/android-NN/android.jar e .../data/annotations.zip
  --ignorar: arquivo com linhas "Classe.metodo PERMISSAO  # motivo" para chamadas que já tratam a falta da
             permissão de propósito (ex.: só funcionam com o pm grant do shell e estão num try/catch).
Saída 0: nada faltando. Saída 1: falta permissão. Saída 2: erro de uso ou arquivo ausente.
"""
import os
import re
import struct
import sys
import zipfile
import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
PRIMITIVOS = {"B": "byte", "C": "char", "D": "double", "F": "float", "I": "int", "J": "long",
              "S": "short", "Z": "boolean", "V": "void"}


# ---------- arquivos .class: só o necessário (pool de constantes, superclasse e interfaces) ----------

def ler_classe(dados):
    """Devolve (nome, superclasse, interfaces, referências) de um .class.
    referências: lista de (classe, método, descritor) de Methodref e InterfaceMethodref."""
    if dados[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("não é um .class")
    n = struct.unpack(">H", dados[8:10])[0]
    pool = [None] * n
    i, p = 1, 10
    while i < n:
        tag = dados[p]
        if tag == 1:  # Utf8
            tam = struct.unpack(">H", dados[p + 1:p + 3])[0]
            pool[i] = ("utf8", dados[p + 3:p + 3 + tam].decode("utf-8", "replace"))
            p += 3 + tam
        elif tag in (3, 4):  # Integer, Float
            p += 5
        elif tag in (5, 6):  # Long, Double ocupam duas posições
            p += 9
            i += 1
        elif tag == 7:  # Class
            pool[i] = ("class", struct.unpack(">H", dados[p + 1:p + 3])[0])
            p += 3
        elif tag in (8, 16, 19, 20):  # String, MethodType, Module, Package
            p += 3
        elif tag in (9, 10, 11):  # Fieldref, Methodref, InterfaceMethodref
            c, nt = struct.unpack(">HH", dados[p + 1:p + 5])
            pool[i] = ("ref", tag, c, nt)
            p += 5
        elif tag == 12:  # NameAndType
            pool[i] = ("nt",) + struct.unpack(">HH", dados[p + 1:p + 5])
            p += 5
        elif tag == 15:  # MethodHandle
            p += 4
        elif tag in (17, 18):  # Dynamic, InvokeDynamic
            p += 5
        else:
            raise ValueError("tag desconhecida %d no pool" % tag)
        i += 1

    def utf(k):
        return pool[k][1]

    def nome_classe(k):
        return utf(pool[k][1]) if k else None

    _, this_c, super_c, n_if = struct.unpack(">HHHH", dados[p:p + 8])
    p += 8
    interfaces = [nome_classe(struct.unpack(">H", dados[p + 2 * j:p + 2 * j + 2])[0]) for j in range(n_if)]
    refs = []
    for e in pool:
        if e and e[0] == "ref" and e[1] in (10, 11):
            _, _, c, nt = e
            _, nome, desc = pool[nt]
            refs.append((nome_classe(c), utf(nome), utf(desc)))
    return nome_classe(this_c), nome_classe(super_c), interfaces, refs


def tipos_parametros(desc):
    """'(Landroid/net/Network;[I)Z' -> ['android.net.Network', 'int[]']"""
    tipos, i = [], 1
    while desc[i] != ")":
        dims = 0
        while desc[i] == "[":
            dims += 1
            i += 1
        if desc[i] == "L":
            fim = desc.index(";", i)
            t = desc[i + 1:fim].replace("/", ".").replace("$", ".")
            i = fim + 1
        else:
            t = PRIMITIVOS[desc[i]]
            i += 1
        tipos.append(t + "[]" * dims)
    return tipos


# ---------- annotations.zip do SDK: @RequiresPermission por método ----------

def separar_params(txt):
    """Separa 'java.util.Map<K, V>, int' no nível de cima (ignora vírgulas dentro de <>)."""
    partes, nivel, atual = [], 0, ""
    for ch in txt:
        if ch == "<":
            nivel += 1
        elif ch == ">":
            nivel -= 1
        if ch == "," and nivel == 0:
            partes.append(atual.strip())
            atual = ""
        else:
            atual += ch
    if atual.strip():
        partes.append(atual.strip())
    return partes


def apagar_generico(t):
    while "<" in t:
        t = re.sub(r"<[^<>]*>", "", t)
    t = t.replace("...", "[]").strip()
    return t


def ler_permissoes_sdk(caminho_zip):
    """Devolve {(classe, método): [(params, tipo, perms, condicional)]}.
    tipo: 'value' (uma), 'allOf' (todas) ou 'anyOf' (qualquer uma)."""
    regras = {}
    with zipfile.ZipFile(caminho_zip) as z:
        for arq in z.namelist():
            if not arq.endswith("annotations.xml"):
                continue
            raiz = ET.fromstring(z.read(arq))
            for item in raiz.iter("item"):
                for an in item.iter("annotation"):
                    if not an.get("name", "").endswith(".RequiresPermission"):
                        continue
                    vals = {v.get("name"): v.get("val") for v in an.iter("val")}
                    tipo = next((k for k in ("value", "allOf", "anyOf") if vals.get(k)), None)
                    if not tipo:
                        continue
                    perms = re.findall(r'"([^"]+)"', vals[tipo])
                    if not perms:
                        continue
                    nome = item.get("name", "")
                    m = re.match(r"^(\S+) (?:.+ )?([\w$]+)\((.*)\)$", nome)
                    if not m:
                        continue  # campos (ações de Intent etc.) e parâmetros ficam de fora
                    classe, metodo, params = m.groups()
                    params = [apagar_generico(x) for x in separar_params(params)]
                    if metodo == classe.split(".")[-1]:
                        metodo = "<init>"
                    cond = vals.get("conditional") == "true"
                    regras.setdefault((classe, metodo), []).append((params, tipo, perms, cond))
    return regras


def params_batem(anotados, reais):
    if len(anotados) != len(reais):
        return False
    for a, r in zip(anotados, reais):
        if a == r:
            continue
        base = a.rstrip("[]")
        # variável de tipo (T, E...) vira Object no bytecode
        if "." not in base and base not in PRIMITIVOS.values() and r.startswith("java.lang.Object"):
            continue
        return False
    return True


# ---------- hierarquia: chamada por subclasse ou pela própria classe do app ----------

class Hierarquia:
    def __init__(self, android_jar, classes_app):
        self.jar = zipfile.ZipFile(android_jar)
        self.cache = dict(classes_app)  # nome interno -> (super, interfaces)

    def pais(self, nome):
        if nome not in self.cache:
            try:
                n, sup, ifs, _ = ler_classe(self.jar.read(nome + ".class"))
                self.cache[nome] = (sup, ifs)
            except KeyError:
                self.cache[nome] = (None, [])
        return self.cache[nome]

    def subindo(self, nome):
        vistos, fila = set(), [nome]
        while fila:
            c = fila.pop(0)
            if not c or c in vistos:
                continue
            vistos.add(c)
            yield c
            sup, ifs = self.pais(c)
            fila.append(sup)
            fila.extend(ifs)


# ---------- manifesto e lista de exceções ----------

def permissoes_manifesto(caminho):
    raiz = ET.parse(caminho).getroot()
    perms = set()
    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for e in raiz.iter(tag):
            perms.add(e.get(ANDROID_NS + "name"))
    return perms


def ler_ignorar(caminho):
    ign = set()
    if not caminho:
        return ign
    with open(caminho, encoding="utf-8") as f:
        for linha in f:
            linha = linha.split("#", 1)[0].strip()
            if linha:
                partes = linha.split()
                if len(partes) != 2:
                    sys.exit("linha inválida em %s: %r (use 'Classe.metodo PERMISSAO')" % (caminho, linha))
                ign.add(tuple(partes))
    return ign


def principal(argv):
    args = [a for a in argv if not a.startswith("--")]
    ignorar = None
    if "--ignorar" in argv:
        ignorar = argv[argv.index("--ignorar") + 1]
        args.remove(ignorar)
    if len(args) != 4:
        print(__doc__)
        return 2
    manifesto, pasta, android_jar, ann_zip = args
    for c in (manifesto, pasta, android_jar, ann_zip):
        if not os.path.exists(c):
            print("ERRO: não achei %s" % c)
            return 2

    declaradas = permissoes_manifesto(manifesto)
    regras = ler_permissoes_sdk(ann_zip)
    if len(regras) < 100:
        print("ERRO: %s tem só %d métodos com permissão; arquivo errado?" % (ann_zip, len(regras)))
        return 2
    ign = ler_ignorar(ignorar)

    proprias, chamadas = {}, []  # chamadas: (classe do app, classe chamada, método, descritor)
    for raiz, _, arqs in os.walk(pasta):
        for a in arqs:
            if a.endswith(".class"):
                with open(os.path.join(raiz, a), "rb") as f:
                    nome, sup, ifs, refs = ler_classe(f.read())
                proprias[nome] = (sup, ifs)
                for c, m, d in refs:
                    chamadas.append((nome, c, m, d))
    if not proprias:
        print("ERRO: nenhuma classe em %s (rode build.sh antes)" % pasta)
        return 2
    hier = Hierarquia(android_jar, proprias)

    faltando, usadas, usadas_cond = {}, set(), set()
    for origem, classe, metodo, desc in chamadas:
        if metodo == "<init>":
            candidatas = [classe]  # construtor não é herdado
        else:
            candidatas = [c for c in hier.subindo(classe) if c not in proprias]
        params = tipos_parametros(desc)
        for cand in candidatas:
            chave = (cand.replace("/", ".").replace("$", "."), metodo)
            achou = False
            for anotados, tipo, perms, cond in regras.get(chave, []):
                if not params_batem(anotados, params):
                    continue
                achou = True
                legivel = "%s.%s" % (cand.split("/")[-1].replace("$", "."), "new" if metodo == "<init>" else metodo)
                quem = origem.split("/")[-1]
                if tipo == "anyOf":
                    ok = any(p in declaradas for p in perms)
                    precisa = [] if ok else [" ou ".join(perms)]
                else:
                    precisa = [p for p in perms if p not in declaradas]
                (usadas_cond if cond else usadas).update(perms if tipo != "anyOf" else [])
                for p in precisa:
                    if (legivel, p) in ign or (quem + "." + metodo, p) in ign:
                        continue
                    faltando.setdefault((p, cond), set()).add("%s (em %s)" % (legivel, quem))
            if achou:
                break  # o método mais próximo na hierarquia decide

    print("checar_permissoes: %d classes do app, %d chamadas, %d permissões no manifesto"
          % (len(proprias), len(chamadas), len(declaradas)))
    if not faltando:
        print("OK: o manifesto declara todas as permissões que o código usa (%s)"
              % (", ".join(sorted(p.replace("android.permission.", "") for p in usadas)) or "nenhuma"))
        return 0
    for (p, cond), onde in sorted(faltando.items()):
        extra = " (o Android pede conforme os argumentos)" if cond else ""
        print("FALTA no AndroidManifest.xml: %s%s" % (p, extra))
        for o in sorted(onde):
            print("    usada por %s" % o)
        if os.environ.get("GITHUB_ACTIONS"):
            print("::error file=app/AndroidManifest.xml::Falta <uses-permission android:name=\"%s\"/>: usada por %s"
                  % (p, "; ".join(sorted(onde))))
    print("Sem essas permissões o Android lança SecurityException e o app fecha. Declare no manifesto ou,"
          " se a chamada já trata a falta de propósito, anote em testes/permissoes_ignorar.txt.")
    return 1


if __name__ == "__main__":
    sys.exit(principal(sys.argv[1:]))
