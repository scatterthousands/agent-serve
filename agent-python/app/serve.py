import asyncio


def selector_loop() -> asyncio.AbstractEventLoop:
    """Provide a loop that psycopg can use on Windows as well as on Unix."""
    return asyncio.SelectorEventLoop()
