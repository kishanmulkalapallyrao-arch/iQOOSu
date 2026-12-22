"""Controlled on-device proxy lifecycle test; sends only synthetic test traffic."""
import socketserver, threading, subprocess, shlex

PORT = 18889
BASE = '/data/adb/iqoosu'

def adb(*args):
    return subprocess.check_output(['adb', *args], timeout=40).decode(errors='replace').strip()

def root(command):
    return adb('shell', 'sux -c '+shlex.quote(command))

def proxy(*args, ok=True):
    out = root('/system/bin/sh '+BASE+'/proxy.sh '+' '.join(map(shlex.quote,args))+'; echo TEST_RC=$?')
    if ok: assert 'TEST_RC=0' in out, out
    else: assert 'TEST_RC=0' not in out, out
    return out

def snapshot():
    return root('for k in http_proxy global_http_proxy_host global_http_proxy_port global_http_proxy_exclusion_list global_proxy_pac_url; do echo "$k=$(runcon u:r:system_app:s0 cmd settings get global "$k")"; done')

class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        self.request.settimeout(2)
        try:
            data=self.request.recv(4096)
            if data: self.request.sendall(b'HTTP/1.1 200 OK\r\nContent-Length: 12\r\nConnection: close\r\n\r\nIQOOSU_TEST\n')
        except (TimeoutError, OSError): pass

if __name__=='__main__':
    initial=snapshot()
    assert 'PROXY_STATE=off' in proxy('status'), 'Test requires routing off'
    server=socketserver.ThreadingTCPServer(('127.0.0.1',PORT), Handler)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    adb('reverse',f'tcp:{PORT}',f'tcp:{PORT}')
    try:
        for mode in ('usb','direct'):
            proxy('on',mode,'127.0.0.1',str(PORT))
            assert 'PROXY_STATE=active' in proxy('status')
            assert f'global_http_proxy_port={PORT}' in snapshot()
            request="{ printf 'GET http://iqoosu.test/ HTTP/1.1\r\nHost: iqoosu.test\r\n\r\n'; sleep 1; } | "+BASE+f'/busybox nc -w 2 127.0.0.1 {PORT}'
            assert 'IQOOSU_TEST' in root(request)
            proxy('off')
            assert snapshot()==initial,'Restore differs from original'
            print(mode+': endpoint, enable, settings, synthetic traffic and exact restore PASS')
        proxy('on','direct','127.0.0.1','1',ok=False)
        assert snapshot()==initial
        print('Unreachable endpoint leaves original settings intact PASS')
        proxy('on','direct','bad;host','8080',ok=False)
        assert snapshot()==initial
        print('Invalid input rejected PASS')
    finally:
        try: proxy('off')
        finally:
            adb('reverse','--remove',f'tcp:{PORT}')
            server.shutdown(); server.server_close()
