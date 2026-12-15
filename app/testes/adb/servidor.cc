// Servidor de mentira do lado do celular (adbd), feito com o BoringSSL e o pairing_auth do AOSP,
// para testar o cliente Java do Jarvis fora do celular.
//  pareamento PORTA CODIGO cert.pem chave.pem   -> imprime "PAREADO <chave publica>" ou "FALHOU"
//  conexao PORTA CHAVE_PUBLICA_BASE64 cert.pem chave.pem -> adbd mínimo: CNXN, STLS, TLS com a chave pareada, shell v2 e exec com entrada (instalar APK)
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
#include <openssl/ssl.h>
#include <openssl/pem.h>
#include <openssl/base64.h>
#include <openssl/bn.h>
#include <openssl/rsa.h>
#include <openssl/err.h>
#include <cstring>
#include <string>
#include <vector>
#include "adb/pairing/pairing_auth.h"

static int ouvir(int porta) {
  int s = socket(AF_INET, SOCK_STREAM, 0); int um = 1;
  setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &um, sizeof(um));
  sockaddr_in a{}; a.sin_family = AF_INET; a.sin_port = htons(porta); a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  if (bind(s, (sockaddr*)&a, sizeof(a)) || listen(s, 1)) { perror("bind"); exit(1); }
  printf("PRONTO\n"); fflush(stdout);
  int c = accept(s, nullptr, nullptr); close(s); return c;
}

static std::string g_chave_esperada;
static int verifica(X509_STORE_CTX* ctx, void*) {
  if (g_chave_esperada.empty()) return 1;  // pareamento: aceita qualquer certificado
  X509* cert = X509_STORE_CTX_get0_cert(ctx);
  if (!cert) return 0;
  EVP_PKEY* pk = X509_get_pubkey(cert); RSA* rsa = EVP_PKEY_get1_RSA(pk);
  std::string b64 = g_chave_esperada.substr(0, g_chave_esperada.find(' '));
  std::vector<uint8_t> bin(b64.size()); size_t n = 0;
  if (!EVP_DecodeBase64(bin.data(), &n, bin.size(), (const uint8_t*)b64.data(), b64.size()) || n != 524) { fprintf(stderr, "base64 ruim %zu\n", n); return 0; }
  uint32_t palavras; memcpy(&palavras, bin.data(), 4);
  BIGNUM* nn = BN_le2bn(bin.data() + 8, 256, nullptr);
  uint32_t e; memcpy(&e, bin.data() + 8 + 512, 4);
  // confere também n0inv e rr
  uint32_t n0inv; memcpy(&n0inv, bin.data() + 4, 4);
  BN_CTX* bc = BN_CTX_new(); BIGNUM* r = BN_new(); BN_set_bit(r, 4096); BIGNUM* rr = BN_new(); BN_mod(rr, r, nn, bc);
  BIGNUM* rrk = BN_le2bn(bin.data() + 8 + 256, 256, nullptr);
  uint32_t n0 = (uint32_t)BN_get_word(nn) ; // só os 32 bits baixos importam se BN_get_word falhar
  { BIGNUM* low = BN_new(); BN_copy(low, nn); BN_mask_bits(low, 32); n0 = (uint32_t)BN_get_word(low); }
  bool ok = palavras == 64 && e == 65537 && BN_cmp(nn, RSA_get0_n(rsa)) == 0 && BN_cmp(rr, rrk) == 0 && (uint32_t)(n0 * n0inv) == 0xffffffffu;
  fprintf(stderr, "chave confere: %d\n", ok);
  return ok ? 1 : 0;
}

static SSL* tls(int fd, const char* cert, const char* chave) {
  SSL_CTX* ctx = SSL_CTX_new(TLS_method());
  SSL_CTX_set_min_proto_version(ctx, TLS1_3_VERSION); SSL_CTX_set_max_proto_version(ctx, TLS1_3_VERSION);
  SSL_CTX_set_cert_verify_callback(ctx, verifica, nullptr);
  SSL_CTX_use_certificate_file(ctx, cert, SSL_FILETYPE_PEM); SSL_CTX_use_PrivateKey_file(ctx, chave, SSL_FILETYPE_PEM);
  SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT, nullptr);
  SSL* ssl = SSL_new(ctx); SSL_set_fd(ssl, fd); SSL_set_accept_state(ssl);
  if (SSL_do_handshake(ssl) != 1) { ERR_print_errors_fp(stderr); printf("FALHOU handshake\n"); exit(2); }
  return ssl;
}
static bool ler(SSL* s, void* b, size_t n) { size_t f = 0; while (f < n) { int r = SSL_read(s, (char*)b + f, n - f); if (r <= 0) return false; f += r; } return true; }
static bool lerfd(int s, void* b, size_t n) { size_t f = 0; while (f < n) { int r = read(s, (char*)b + f, n - f); if (r <= 0) return false; f += r; } return true; }

static int pareamento(int porta, const char* codigo, const char* cert, const char* chave) {
  int fd = ouvir(porta);
  SSL* s = tls(fd, cert, chave);
  static const char kLabel[] = "adb-label";
  std::vector<uint8_t> senha(codigo, codigo + strlen(codigo));
  uint8_t ekm[64];
  SSL_export_keying_material(s, ekm, 64, kLabel, sizeof(kLabel), nullptr, 0, 0);
  senha.insert(senha.end(), ekm, ekm + 64);
  PairingAuthCtx* a = pairing_auth_server_new(senha.data(), senha.size());
  std::vector<uint8_t> msg(pairing_auth_msg_size(a)); pairing_auth_get_spake2_msg(a, msg.data());
  uint8_t h[6] = {1, 0}; uint32_t t = htonl(msg.size()); memcpy(h + 2, &t, 4);
  SSL_write(s, h, 6); SSL_write(s, msg.data(), msg.size());
  uint8_t hd[6]; if (!ler(s, hd, 6) || hd[0] != 1 || hd[1] != 0) { printf("FALHOU cabecalho spake\n"); return 1; }
  uint32_t tam; memcpy(&tam, hd + 2, 4); tam = ntohl(tam);
  std::vector<uint8_t> dele(tam); ler(s, dele.data(), tam);
  if (!pairing_auth_init_cipher(a, dele.data(), dele.size())) { printf("FALHOU spake\n"); return 1; }
  std::vector<uint8_t> info(8192, 0); info[0] = 1; strcpy((char*)info.data() + 1, "adb-TESTE123-AbCdEf");
  std::vector<uint8_t> cif(pairing_auth_safe_encrypted_size(a, info.size())); size_t cn;
  pairing_auth_encrypt(a, info.data(), info.size(), cif.data(), &cn); cif.resize(cn);
  h[1] = 1; t = htonl(cif.size()); memcpy(h + 2, &t, 4); SSL_write(s, h, 6); SSL_write(s, cif.data(), cif.size());
  if (!ler(s, hd, 6) || hd[1] != 1) { printf("FALHOU cabecalho peerinfo\n"); return 1; }
  memcpy(&tam, hd + 2, 4); tam = ntohl(tam);
  std::vector<uint8_t> c2(tam); ler(s, c2.data(), tam);
  std::vector<uint8_t> claro(pairing_auth_safe_decrypted_size(a, c2.data(), c2.size())); size_t dn;
  if (!pairing_auth_decrypt(a, c2.data(), c2.size(), claro.data(), &dn) || dn != 8192) { printf("FALHOU decifrar (codigo errado?)\n"); return 1; }
  printf("PAREADO tipo=%d %s\n", claro[0], (char*)claro.data() + 1);
  SSL_shutdown(s); close(fd); return 0;
}

// ---- mensagens do protocolo ADB
struct Msg { uint32_t cmd, a0, a1; std::string dados; };
static const uint32_t CNXN = 0x4e584e43, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257, STLS = 0x534C5453;
template <class F> static bool lerMsg(F lerf, Msg& m) {
  uint32_t h[6]; if (!lerf(h, 24)) return false;
  if ((h[0] ^ 0xffffffffu) != h[5]) { fprintf(stderr, "magic errado\n"); return false; }
  m.cmd = h[0]; m.a0 = h[1]; m.a1 = h[2]; m.dados.assign(h[3], 0);
  return h[3] == 0 || lerf(m.dados.data(), h[3]);
}
static std::string montar(uint32_t c, uint32_t a0, uint32_t a1, const std::string& d) {
  uint32_t soma = 0; for (unsigned char x : d) soma += x;
  uint32_t h[6] = {c, a0, a1, (uint32_t)d.size(), soma, c ^ 0xffffffffu};
  return std::string((char*)h, 24) + d;
}

static int conexao(int porta, const char* chavePub, const char* cert, const char* chave) {
  g_chave_esperada = chavePub;
  int fd = ouvir(porta);
  Msg m;
  if (!lerMsg([&](void* b, size_t n) { return lerfd(fd, b, n); }, m) || m.cmd != CNXN) { printf("FALHOU cnxn\n"); return 1; }
  fprintf(stderr, "CNXN versao=%08x banner=%s\n", m.a0, m.dados.c_str());
  std::string p = montar(STLS, 0x01000000, 0, ""); write(fd, p.data(), p.size());
  if (!lerMsg([&](void* b, size_t n) { return lerfd(fd, b, n); }, m) || m.cmd != STLS) { printf("FALHOU stls\n"); return 1; }
  SSL* s = tls(fd, cert, chave);
  auto L = [&](void* b, size_t n) { return ler(s, b, n); };
  auto E = [&](const std::string& x) { SSL_write(s, x.data(), x.size()); };
  E(montar(CNXN, 0x01000001, 256 * 1024, "device::ro.product.name=teste;ro.product.model=Teste;features=shell_v2,cmd"));
  int comandos = 0;
  while (lerMsg(L, m)) {
    if (m.cmd == OPEN) {
      std::string svc = m.dados.c_str();
      fprintf(stderr, "OPEN %s\n", svc.c_str());
      uint32_t meu = 100 + comandos, dele = m.a0;
      E(montar(OKAY, meu, dele, ""));
      if (svc.rfind("exec:cmd package install", 0) == 0) {
        // como o "adb install": o APK chega pela entrada (WRTE), um OKAY por pedaço; responde em texto puro
        size_t p = svc.find("-S ");
        long esperado = p == std::string::npos ? -1 : atol(svc.c_str() + p + 3), recebido = 0;
        uint32_t soma = 0;
        while (recebido < esperado) {
          if (!lerMsg(L, m)) { printf("FALHOU exec\n"); return 1; }
          if (m.cmd != WRTE) continue;
          for (unsigned char x : m.dados) soma = soma * 31 + x;
          recebido += m.dados.size();
          E(montar(OKAY, meu, dele, ""));
        }
        char r[80];
        snprintf(r, sizeof r, recebido == esperado ? "Success soma=%u\n" : "Failure [tamanho %u]\n", recebido == esperado ? soma : (uint32_t)recebido);
        E(montar(WRTE, meu, dele, r));
        if (!lerMsg(L, m) || m.cmd != OKAY) { printf("FALHOU okay exec\n"); return 1; }
        E(montar(CLSE, meu, dele, ""));
        comandos++;
        continue;
      }
      std::string saida, erro; int codigo = 0;
      if (svc == "shell,v2,raw:echo oi") saida = "oi\n";
      else if (svc == "shell,v2,raw:false") { erro = "deu erro\n"; codigo = 1; }
      else if (svc.rfind("shell,v2,raw:grande", 0) == 0) saida = std::string(300000, 'x');
      else saida = "?" + svc;
      auto pacote = [&](uint8_t id, const std::string& d) { std::string q(5, 0); q[0] = id; uint32_t n = d.size(); memcpy(&q[1], &n, 4); return q + d; };
      std::string tudo = pacote(1, saida) + (erro.empty() ? "" : pacote(2, erro)) + pacote(3, std::string(1, (char)codigo));
      // manda em pedaços, esperando o OKAY de cada um (controle de fluxo do protocolo)
      for (size_t i = 0; i < tudo.size(); i += 4096) {
        E(montar(WRTE, meu, dele, tudo.substr(i, 4096)));
        if (!lerMsg(L, m) || m.cmd != OKAY) { printf("FALHOU okay\n"); return 1; }
      }
      E(montar(CLSE, meu, dele, ""));
      comandos++;
    } else if (m.cmd == CLSE) {
      // cliente fechou o lado dele
    }
  }
  printf("FIM comandos=%d\n", comandos);
  return 0;
}

int main(int argc, char** argv) {
  if (argc < 6) { fprintf(stderr, "uso\n"); return 1; }
  std::string modo = argv[1];
  if (modo == "pareamento") return pareamento(atoi(argv[2]), argv[3], argv[4], argv[5]);
  return conexao(atoi(argv[2]), argv[3], argv[4], argv[5]);
}
