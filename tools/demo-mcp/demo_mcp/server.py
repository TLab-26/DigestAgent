"""HTTP-интерфейс демонстрационного источника."""

import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from .protocol import handle_rpc
from .ui import render_page
from .updates import Updates


class DemoHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server: "DemoServer"

    def do_GET(self) -> None:
        path = urlsplit(self.path).path
        if path == "/ui":
            self.page()
        elif path in ("/mcp/demo", "/admin/updates"):
            self.send_response(405)
            self.send_header("Allow", "POST")
            self.send_header("Content-Length", "0")
            self.end_headers()
        else:
            self.send_error(404)

    def do_POST(self) -> None:
        path = urlsplit(self.path).path
        if path not in ("/mcp/demo", "/admin/updates"):
            self.send_error(404)
            return
        try:
            size = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self.send_error(400)
            return
        if not 0 <= size <= 1024 * 1024:
            self.send_error(413)
            return
        body = self.rfile.read(size)
        if path == "/admin/updates":
            self.submit(body)
            return
        reply = handle_rpc(body, self.server.updates)
        if reply is None:
            self.respond(202, "application/json", "")
        else:
            self.respond(200, "application/json", json.dumps(reply, ensure_ascii=False))

    def submit(self, body: bytes) -> None:
        if self.headers.get_content_type() != "application/x-www-form-urlencoded":
            self.page(400, "Отправьте запись через форму.")
            return
        if self.headers.get("Sec-Fetch-Site") == "cross-site":
            self.page(400, "Откройте форму на странице источника.")
            return
        try:
            fields = parse_qs(body.decode("utf-8"), keep_blank_values=True, errors="strict")
        except UnicodeError:
            self.page(400, "Используйте кодировку UTF-8.")
            return
        title = fields.get("title", [""])[0]
        text = fields.get("body", [""])[0]
        try:
            self.server.updates.add(title, text)
        except ValueError as error:
            self.page(400, str(error), title, text)
            return
        self.page(200, "Запись добавлена. Агент увидит её при следующем запросе.")

    def page(self, status: int = 200, message: str = "", title: str = "", body: str = "") -> None:
        html = render_page(self.server.updates.snapshot(), status, message, title, body)
        self.respond(status, "text/html", html)

    def respond(self, status: int, content_type: str, text: str) -> None:
        data = text.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", f"{content_type}; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)


class DemoServer(ThreadingHTTPServer):
    request_queue_size = 64

    def __init__(self, address: tuple[str, int], updates: Updates | None = None):
        self.updates = updates if updates is not None else Updates()
        super().__init__(address, DemoHandler)
