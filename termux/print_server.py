#!/usr/bin/env python3
"""
print_server.py
----------------
এই স্ক্রিপ্টটা Termux-এর ভেতরে চলে (আপনার Android ফোনেই)।
এটা লোকাল একটা HTTP সার্ভার চালায় (http://127.0.0.1:8085) যেটা
Shohoz Print অ্যাপ থেকে PDF ফাইল রিসিভ করে CUPS (এবং captdriver) এর
মাধ্যমে Canon LBP6320 প্রিন্টারে পাঠিয়ে দেয়।

আগে থেকে যা লাগবে (SETUP_GUIDE.md এ বিস্তারিত আছে):
  pkg install python cups -y
  CUPS এ প্রিন্টার অ্যাড করা থাকতে হবে, নাম দিতে হবে: shohoz_printer
  (অথবা নিচে PRINTER_NAME ভ্যারিয়েবল বদলে দিন)

চালানোর নিয়ম:
  python print_server.py
"""

import http.server
import socketserver
import subprocess
import tempfile
import os
import cgi
import json

PORT = 8085
PRINTER_NAME = "shohoz_printer"  # CUPS এ যে নামে প্রিন্টার অ্যাড করা হয়েছে


class Handler(http.server.BaseHTTPRequestHandler):

    def _send_json(self, status_code, obj):
        self.send_response(status_code)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(obj, ensure_ascii=False).encode("utf-8"))

    def do_GET(self):
        if self.path == "/status":
            try:
                out = subprocess.run(
                    ["lpstat", "-p", PRINTER_NAME],
                    capture_output=True, text=True, timeout=10
                )
                ok = out.returncode == 0
                self._send_json(200 if ok else 500, {
                    "printer": PRINTER_NAME,
                    "reachable": ok,
                    "detail": out.stdout.strip() or out.stderr.strip()
                })
            except Exception as e:
                self._send_json(500, {"error": str(e)})
        else:
            self._send_json(404, {"error": "not found"})

    def do_POST(self):
        if self.path != "/print":
            self._send_json(404, {"error": "not found"})
            return

        content_type = self.headers.get("Content-Type", "")
        if "multipart/form-data" not in content_type:
            self._send_json(400, {"error": "multipart/form-data দরকার"})
            return

        form = cgi.FieldStorage(
            fp=self.rfile,
            headers=self.headers,
            environ={"REQUEST_METHOD": "POST", "CONTENT_TYPE": content_type}
        )

        if "file" not in form:
            self._send_json(400, {"error": "'file' ফিল্ড পাওয়া যায়নি"})
            return

        file_item = form["file"]
        data = file_item.file.read()

        tmp_path = None
        try:
            with tempfile.NamedTemporaryFile(suffix=".pdf", delete=False) as tmp:
                tmp.write(data)
                tmp_path = tmp.name

            result = subprocess.run(
                ["lp", "-d", PRINTER_NAME, tmp_path],
                capture_output=True, text=True, timeout=60
            )

            if result.returncode == 0:
                self._send_json(200, {
                    "ok": True,
                    "message": "প্রিন্ট জব CUPS-এ পাঠানো হয়েছে",
                    "detail": result.stdout.strip()
                })
            else:
                self._send_json(500, {
                    "ok": False,
                    "message": "প্রিন্ট করতে ব্যর্থ",
                    "detail": result.stderr.strip() or result.stdout.strip()
                })
        except Exception as e:
            self._send_json(500, {"ok": False, "error": str(e)})
        finally:
            if tmp_path and os.path.exists(tmp_path):
                os.remove(tmp_path)


if __name__ == "__main__":
    with socketserver.TCPServer(("127.0.0.1", PORT), Handler) as httpd:
        print(f"Print server চালু হয়েছে: http://127.0.0.1:{PORT}")
        print(f"প্রিন্টার নাম (CUPS): {PRINTER_NAME}")
        httpd.serve_forever()
