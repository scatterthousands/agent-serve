"""Create a development dotenv file with independent random secrets."""

from pathlib import Path
from secrets import token_hex

ROOT = Path(__file__).resolve().parents[1]
SECRET_LENGTHS = {
    "MYSQL_PASSWORD": 24,
    "MYSQL_ROOT_PASSWORD": 24,
    "POSTGRES_PASSWORD": 24,
    "POSTGRES_ADMIN_PASSWORD": 24,
    "SMARTSHOP_JWT_SECRET": 48,
    "SMARTSHOP_INTERNAL_SECRET": 48,
    "SMARTSHOP_DEMO_PASSWORD": 12,
}


def main() -> None:
    lines = (ROOT / ".env.example").read_text(encoding="utf-8").splitlines()
    configured = []
    for line in lines:
        key, separator, value = line.partition("=")
        if key in SECRET_LENGTHS and not value:
            line = key + separator + token_hex(SECRET_LENGTHS[key])
        configured.append(line)
    try:
        with (ROOT / ".env").open("x", encoding="utf-8") as output:
            output.write("\n".join(configured) + "\n")
    except FileExistsError:
        print(".env 已存在。")
        return
    print("已创建 .env。演示账号密码位于 SMARTSHOP_DEMO_PASSWORD。")


if __name__ == "__main__":
    main()
