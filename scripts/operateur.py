"""Un faux opérateur : reçoit les MMS que le téléphone envoie et répond qu'ils sont partis."""
import http.server, threading

PORT = 8099
recus = []


class Poste(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        if "chunked" in self.headers.get("Transfer-Encoding", ""):
            b = b""
            while n := int(self.rfile.readline(), 16):
                b += self.rfile.read(n)
                self.rfile.readline()
            self.rfile.readline()
        else:
            b = self.rfile.read(int(self.headers["Content-Length"]))
        recus.append(b)
        i = b.index(0x98) + 1  # le numéro de l'envoi, à rendre tel quel
        r = b"\x8c\x81\x98" + b[i:b.index(0, i) + 1] + b"\x8d\x92\x92\x80\x8bessai\0"
        self.send_response(200)
        self.send_header("Content-Type", "application/vnd.wap.mms-message")
        self.send_header("Content-Length", str(len(r)))
        self.end_headers()
        self.wfile.write(r)


def ouvrir_operateur():
    s = http.server.ThreadingHTTPServer(("0.0.0.0", PORT), Poste)
    threading.Thread(target=s.serve_forever, daemon=True).start()
