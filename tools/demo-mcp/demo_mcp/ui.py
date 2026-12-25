from html import escape
from pathlib import Path
from string import Template

from .updates import Update


PAGE = Template(Path(__file__).with_name("page.html").read_text(encoding="utf-8"))


def render_entry(entry: Update) -> str:
    return f"""
    <li>
      <time datetime="{entry.date.isoformat()}">{entry.date:%d.%m.%Y · %H:%M:%S} UTC</time>
      <h3>{escape(entry.title)}</h3>
      <p>{escape(entry.body)}</p>
      <code>{escape(entry.link)}</code>
    </li>"""


def render_page(entries: list[Update], status: int, message: str, title: str, body: str) -> str:
    return PAGE.substitute(
        title=escape(title),
        body=escape(body),
        role="alert" if status == 400 else "status",
        message=escape(message),
        count=len(entries),
        entries="".join(render_entry(entry) for entry in reversed(entries)),
    )
