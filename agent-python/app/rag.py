import hashlib
import math
import re
from collections import Counter
from pathlib import Path

from psycopg import AsyncConnection
from psycopg.rows import dict_row

DIMENSIONS = 384
SYNONYMS = {
    "耳机": "耳机 蓝牙 headset headphones earbud earbuds",
    "主动降噪": "主动降噪 ANC noise cancelling cancellation",
    "故障": "故障 没声音 无声音 没有声音 失灵 一边不响 单侧 左边 右边 disconnected",
    "退货": "退货 退款 售后 退换 return refund warranty",
    "配对": "配对 连接 蓝牙 pairing pair bluetooth",
    "充电": "充电 充电宝 快充 电源 charging powerbank",
}


def embed(text: str) -> list[float]:
    text = text.lower()
    for trigger, expansion in SYNONYMS.items():
        if any(word.lower() in text for word in expansion.split()):
            text += " " + trigger + " " + expansion.lower()
    terms = re.findall(r"[a-z0-9-]+", text)
    for phrase in re.findall(r"[\u3400-\u9fff]+", text):
        terms.extend(phrase[index : index + 2] for index in range(len(phrase) - 1))
    vector = [0.0] * DIMENSIONS
    for term, count in Counter(terms).items():
        digest = hashlib.blake2b(term.encode(), digest_size=4).digest()
        slot = int.from_bytes(digest, "big") % DIMENSIONS
        vector[slot] += math.log1p(count) * (1 if digest[0] & 1 else -1)
    norm = math.sqrt(sum(value * value for value in vector))
    return [value / norm for value in vector] if norm else vector


def vector_literal(vector: list[float]) -> str:
    return "[" + ",".join(f"{value:.8f}" for value in vector) + "]"


def load_chunks(directory: Path) -> list[tuple[str, str, str, list[float]]]:
    chunks = []
    for file in sorted(directory.glob("*.md")):
        title = file.stem
        for block in re.split(r"\n#{1,3}\s+", "\n" + file.read_text(encoding="utf-8")):
            block = block.strip()
            if not block:
                continue
            first, _, body = block.partition("\n")
            if not body.strip():
                continue
            title = first.strip() or title
            paragraphs = re.split(r"\n\s*\n", body.strip())
            for paragraph in paragraphs:
                for start in range(0, len(paragraph), 380):
                    excerpt = paragraph[start : start + 420].strip()
                    chunks.append((file.name, title, excerpt, embed(title + " " + excerpt)))
    return chunks


class Knowledge:
    def __init__(self, directory: Path, db: AsyncConnection | None = None):
        self.chunks = load_chunks(directory)
        self.db = db

    async def setup(self) -> None:
        if self.db is None:
            return
        async with self.db.transaction(), self.db.cursor() as cursor:
            await cursor.execute(
                "CREATE TABLE IF NOT EXISTS agent_knowledge_chunks ("
                "id TEXT PRIMARY KEY, source TEXT NOT NULL, title TEXT NOT NULL, "
                "excerpt TEXT NOT NULL, embedding VECTOR(384) NOT NULL)"
            )
            await cursor.execute("LOCK TABLE agent_knowledge_chunks IN EXCLUSIVE MODE")
            records = [
                (
                    hashlib.sha256(f"{source}\n{title}\n{excerpt}".encode()).hexdigest(),
                    source,
                    title,
                    excerpt,
                    vector_literal(vector),
                )
                for source, title, excerpt, vector in self.chunks
            ]
            await cursor.executemany(
                "INSERT INTO agent_knowledge_chunks VALUES (%s, %s, %s, %s, %s::vector) "
                "ON CONFLICT (id) DO UPDATE SET embedding=EXCLUDED.embedding",
                records,
            )
            await cursor.execute(
                "DELETE FROM agent_knowledge_chunks WHERE id != ALL(%s)",
                ([record[0] for record in records],),
            )

    async def search(self, query: str, limit: int = 3) -> list[dict[str, str]]:
        vector = embed(query)
        if not any(vector):
            return []
        if self.db is None:
            matches = [
                {
                    "source": source,
                    "title": title,
                    "excerpt": excerpt,
                    "score": sum(a * b for a, b in zip(vector, candidate, strict=True)),
                }
                for source, title, excerpt, candidate in self.chunks
            ]
            matches.sort(key=lambda hit: hit["score"], reverse=True)
        else:
            literal = vector_literal(vector)
            async with self.db.cursor(row_factory=dict_row) as cursor:
                await cursor.execute(
                    "SELECT source, title, excerpt, 1 - (embedding <=> %s::vector) AS score "
                    "FROM agent_knowledge_chunks ORDER BY embedding <=> %s::vector, id LIMIT %s",
                    (literal, literal, limit),
                )
                matches = await cursor.fetchall()
        threshold = max(0.19, matches[0]["score"] * 0.70) if matches else 0.19
        return [
            {field: hit[field] for field in ("source", "title", "excerpt")}
            for hit in matches[:limit]
            if hit["score"] >= threshold
        ]
