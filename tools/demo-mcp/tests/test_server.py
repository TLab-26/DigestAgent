import json
import unittest
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime, timedelta
from html import escape
from html.parser import HTMLParser
from http.client import HTTPConnection
from threading import Thread
from urllib.parse import urlencode

from demo_mcp.server import DemoServer
from demo_mcp.updates import Updates


class Form(HTMLParser):
    def __init__(self, html):
        super().__init__()
        self.method = self.action = None
        self.fields = {}
        self.feed(html)

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "form":
            self.method = attrs["method"].upper()
            self.action = attrs["action"]
        if tag in ("input", "textarea"):
            self.fields[tag] = attrs["name"]


class ServerTests(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 12, 24, 14, 15, 16, 123456, UTC)
        self.start_server()

    def start_server(self):
        self.server = DemoServer(("127.0.0.1", 0), Updates(lambda: self.now))
        thread = Thread(target=self.server.serve_forever, args=(0.01,))
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def request(self, method, path, data=None, mime="application/json"):
        client = HTTPConnection(*self.server.server_address, timeout=5)
        try:
            client.request(method, path, data, {"Content-Type": mime})
            response = client.getresponse()
            return response.status, response.getheader("Content-Type"), response.read().decode()
        finally:
            client.close()

    def rpc(self, method, **params):
        body = {"jsonrpc": "2.0", "id": "demo-1", "method": method, "params": params}
        status, mime, text = self.request("POST", "/mcp/demo", json.dumps(body))
        self.assertEqual(status, 200)
        self.assertEqual(mime.split(";")[0], "application/json")
        response = json.loads(text)
        self.assertEqual(response["jsonrpc"], "2.0")
        self.assertEqual(response["id"], "demo-1")
        return response["result"]

    def call(self, start, end):
        return self.rpc("tools/call", name="list_updates", arguments={"from": start, "to": end})

    def last_day(self):
        result = self.call((self.now - timedelta(days=1)).isoformat(), self.now.isoformat())
        self.assertNotIn("isError", result)
        self.assertEqual(result["content"][0]["type"], "text")
        return json.loads(result["content"][0]["text"])

    def ui(self):
        status, mime, html = self.request("GET", "/ui")
        self.assertEqual((status, mime), (200, "text/html; charset=utf-8"))
        return html

    def submit(self, form, title, body, expected=200):
        data = urlencode({form.fields["input"]: title, form.fields["textarea"]: body})
        status, mime, html = self.request(
            form.method, form.action, data, "application/x-www-form-urlencoded"
        )
        self.assertEqual((status, mime), (expected, "text/html; charset=utf-8"))
        return html

    def test_mcp_handshake_and_schema(self):
        init = self.rpc("initialize")
        self.assertEqual(init["protocolVersion"], "2025-06-18")
        self.assertIn("tools", init["capabilities"])
        notification = '{"jsonrpc":"2.0","method":"notifications/initialized"}'
        status, _, body = self.request("POST", "/mcp/demo", notification)
        self.assertEqual((status, body), (202, ""))
        (tool,) = self.rpc("tools/list")["tools"]
        self.assertEqual(tool["name"], "list_updates")
        schema = tool["inputSchema"]
        self.assertCountEqual(schema["required"], ["from", "to"])
        for name in schema["required"]:
            self.assertEqual(schema["properties"][name]["format"], "date-time")

    def test_initial_entries_follow_clock(self):
        for _ in range(2):
            records = self.last_day()
            self.assertEqual(len(records), 3)
            self.assertEqual(len({r["link"] for r in records}), 3)
            for record, age in zip(records, (3, 2, 1), strict=True):
                self.assertEqual(set(record), {"title", "body", "date", "updatedAt", "link"})
                self.assertEqual(record["date"], record["updatedAt"])
                stamp = datetime.fromisoformat(record["date"])
                self.assertEqual(stamp.utcoffset(), timedelta(0))
                self.assertEqual(self.now - stamp, timedelta(hours=age))
            self.now += timedelta(days=30)

    def test_inclusive_bounds_empty_and_invalid_periods(self):
        stamp = "2026-12-24T13:15:16.123456Z"
        result = self.call(stamp, "2026-12-24T17:15:16.123456+04:00")
        self.assertEqual(json.loads(result["content"][0]["text"]), self.last_day()[-1:])
        later = "2026-12-24T13:15:16.123456001Z"
        empty = self.call(later, self.now.isoformat())
        self.assertNotIn("isError", empty)
        self.assertEqual(empty["content"][0]["text"], "[]")
        for start, end in ((later, stamp), ("invalid", stamp), (stamp, None)):
            with self.subTest(start=start, end=end):
                self.assertTrue(self.call(start, end)["isError"])

    def test_unknown_routes_and_malformed_rpc(self):
        for method in ("GET", "POST"):
            self.assertEqual(self.request(method, "/mcp/missing")[0], 404)
        for body, code in (("{", -32700), ("[]", -32600)):
            reply = self.request("POST", "/mcp/demo", body)[2]
            self.assertEqual(json.loads(reply)["error"]["code"], code)

    def test_form_submission_is_visible_in_html_and_next_call(self):
        before = self.last_day()
        page = self.ui()
        for item in before:
            self.assertIn(item["title"], page)
        form = Form(page)
        self.assertEqual((form.method, form.action), ("POST", "/admin/updates"))
        self.assertEqual(form.fields, {"input": "title", "textarea": "body"})
        for label in ("Заголовок", "Текст", "Добавить"):
            self.assertIn(label, page)
        title, body = 'Метка <>&"Тест"', 'Релиз <script> & "готов"'
        reply = self.submit(form, " " + title, body + " ")
        self.assertIn("Запись добавлена", reply)
        for html in (reply, self.ui()):
            for value in (title, body):
                self.assertIn(escape(value), html)
                self.assertNotIn(value, html)
        records = self.last_day()
        self.assertEqual(records[:-1], before)
        added = records[-1]
        self.assertEqual((added["title"], added["body"]), (title, body))
        self.assertEqual(added["date"], self.now.isoformat())
        self.assertEqual(added["updatedAt"], added["date"])
        self.assertTrue(added["link"].startswith("https://demo.local/updates/"))
        self.now += timedelta(hours=2)
        self.assertEqual(self.last_day()[-1], added)
        self.now += timedelta(days=1)
        self.assertEqual(len(self.last_day()), len(before))
        self.assertIn(escape(title), self.ui())

    def test_invalid_submission_preserves_data(self):
        form = Form(self.ui())
        before = self.last_day()
        for title, body in [("", "Текст"), (" \t", "Текст"), ("Тема", ""), ("Тема", " \n ")]:
            with self.subTest(title=title, body=body):
                page = self.submit(form, title, body, 400)
                self.assertIn("Заполните", page)
                self.assertEqual(self.last_day(), before)

    def test_missing_field_and_invalid_utf8_do_not_create_records(self):
        before = self.last_day()
        for data in ("title=missing", "body=missing", "title=%FF&body=test"):
            status, _, page = self.request(
                "POST", "/admin/updates", data, "application/x-www-form-urlencoded"
            )
            self.assertEqual(status, 400)
            self.assertIn('role="alert"', page)
            self.assertEqual(self.last_day(), before)

    def test_manual_record_can_be_selected_without_initial_records(self):
        self.submit(Form(self.ui()), "Релиз", "Готово")
        stamp = self.now.isoformat()
        self.now += timedelta(minutes=20)
        result = self.call(stamp, self.now.isoformat())
        (record,) = json.loads(result["content"][0]["text"])
        self.assertEqual((record["title"], record["date"]), ("Релиз", stamp))

    def test_concurrent_readers_and_writers(self):
        form = Form(self.ui())
        initial = self.last_day()

        def post_and_read(i):
            self.submit(form, f"Сборка {i}", "Готово")
            return self.last_day()

        with ThreadPoolExecutor(max_workers=8) as pool:
            snapshots = list(pool.map(post_and_read, range(16)))
        final = self.last_day()
        self.assertEqual(len(final), len(initial) + 16)
        self.assertEqual(len({r["link"] for r in final}), len(final))
        for i, records in enumerate(snapshots):
            self.assertEqual(records, final[:len(records)])
            self.assertIn(f"Сборка {i}", [r["title"] for r in records])

    def test_restart_discards_only_manual_entries(self):
        initial = self.last_day()
        self.submit(Form(self.ui()), "Временная запись", "Текст")
        self.assertEqual(len(self.last_day()), len(initial) + 1)
        self.doCleanups()
        self.start_server()
        self.assertEqual(self.last_day(), initial)
        self.assertNotIn("Временная запись", self.ui())
