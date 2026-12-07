import time
import termuxgui as tg

html = open('/data/data/com.termux/files/home/jarvis/ui/bolha.html').read()

with tg.Connection() as c:
    original = c.send_read_msg
    def corrigido(msg):
        r = original(msg)
        if msg.get("method") == "newActivity" and isinstance(r, int):
            return [r, None]
        return r
    c.send_read_msg = corrigido

    print('1. conectado ao Termux:GUI')
    a = tg.Activity(c, overlay=True)
    print('2. janela flutuante aberta')
    w = tg.WebView(a)
    w.allowjavascript(True)
    w.setdata(html)
    print('3. bolha carregada')
    for est in ['ouvindo', 'pensando', 'falando', 'executando', 'espera']:
        time.sleep(2)
        w.evaluatejs(f"setEstado('{est}')")
        print('   estado:', est)
    time.sleep(2)
    a.finish()
print('4. fim do teste')
