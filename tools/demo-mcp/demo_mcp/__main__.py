import os

from .server import DemoServer


def main() -> None:
    host = os.environ.get("DEMO_MCP_HOST", "127.0.0.1")
    with DemoServer((host, 8092)) as server:
        print(f"http://{host}:8092/mcp/demo", flush=True)
        print(f"http://{host}:8092/ui", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
