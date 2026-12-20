# 生成或降级计算嵌入，按组织和模型配置检索相关分片。

import hashlib
import math
import re

import httpx
import psycopg
from psycopg.rows import dict_row

from .chunker import split_document
from .config import settings
from .models import ReferenceDocument


class Embeddings:
    # 用配置标识向量空间，方便检索时匹配以相同模型和维度建立的索引。
    def profile(self) -> str:
        if settings.embedding_base_url and settings.embedding_api_key:
            value=settings.embedding_base_url.rstrip('/')+"|"+settings.embedding_model+"|"+str(settings.embedding_dimensions)
            return "remote:"+hashlib.sha256(value.encode()).hexdigest()[:32]
        return "local_hash_v1:"+str(settings.embedding_dimensions)

    def create(self, text: str) -> list[float]:
        if settings.embedding_base_url and settings.embedding_api_key:
            response = httpx.post(
                f"{settings.embedding_base_url.rstrip('/')}/embeddings",
                headers={"Authorization": f"Bearer {settings.embedding_api_key}"},
                json={
                    "model": settings.embedding_model,
                    "input": text,
                    "dimensions": settings.embedding_dimensions,
                },
                timeout=30,
            )
            response.raise_for_status()
            return response.json()["data"][0]["embedding"]
        return self._local_hash_embedding(text)

    def create_many(self, texts: list[str]) -> list[list[float]]:
        """Generate embeddings for multiple document chunks in one operation."""
        if not texts:
            return []

        if settings.embedding_base_url and settings.embedding_api_key:
            response = httpx.post(
                f"{settings.embedding_base_url.rstrip('/')}/embeddings",
                headers={"Authorization": f"Bearer {settings.embedding_api_key}"},
                json={
                    "model": settings.embedding_model,
                    "input": texts,
                    "dimensions": settings.embedding_dimensions,
                },
                timeout=30,
            )
            response.raise_for_status()

            # 向量接口可以乱序返回，按输入序号恢复顺序再与分片配对。
            data = sorted(
                response.json()["data"],
                key=lambda item: item.get("index", 0),
            )
            vectors = [item["embedding"] for item in data]

            if len(vectors) != len(texts):
                raise ValueError("Embedding result count does not match text count")
            if any(len(vector) != settings.embedding_dimensions for vector in vectors):
                raise ValueError("Embedding result has an invalid dimension")

            return vectors

        return [self._local_hash_embedding(text) for text in texts]

    def _local_hash_embedding(self, text: str) -> list[float]:
        # An offline deterministic fallback. Production should configure a real
        # embedding endpoint; keeping the dimensions stable preserves pgvector data.
        normalized = re.sub(r"\s+", " ", text.lower()).strip()
        tokens = re.findall(r"[a-z0-9_]+|[\u4e00-\u9fff]", normalized)
        tokens += [normalized[index:index + 2] for index in range(max(0, len(normalized) - 1))]
        vector = [0.0] * settings.embedding_dimensions
        for token in tokens:
            digest = hashlib.sha256(token.encode("utf-8")).digest()
            index = int.from_bytes(digest[:4], "big") % len(vector)
            vector[index] += 1.0 if digest[4] & 1 else -1.0
        norm = math.sqrt(sum(value * value for value in vector)) or 1.0
        return [value / norm for value in vector]


class RagStore:
    def __init__(self) -> None:
        self.embeddings = Embeddings()

    def _connect(self):
        url = settings.database_url.replace("postgresql+psycopg://", "postgresql://")
        return psycopg.connect(url, row_factory=dict_row)

    @staticmethod
    def _vector(values: list[float]) -> str:
        return "[" + ",".join(f"{value:.9f}" for value in values) + "]"

    def search(self, organization_id: str | None, query: str, top_k: int = 5,
               *, query_vector: list[float] | None = None) -> list[dict]:
        # 按组织范围检索同配置的当前版本分片，并兼容仍只有整篇向量的旧资料。
        embedding = self._vector(self.embeddings.create(query) if query_vector is None else query_vector)
        with self._connect() as connection, connection.cursor() as cursor:
            if organization_id:
                cursor.execute(
                    "WITH candidates AS ("
                    " SELECT d.id::text AS id,d.source,d.version,c.content,c.chunk_index,"
                    " d.metadata_json AS metadata,c.embedding AS candidate_embedding"
                    " FROM rag_document_chunks c JOIN rag_documents d ON d.id=c.document_id"
                    " WHERE (d.organization_id=%s OR d.organization_id IS NULL)"
                    " AND c.embedding_profile=%s AND c.document_version=d.version"
                    " UNION ALL"
                    " SELECT d.id::text,d.source,d.version,d.content,-1,d.metadata_json,d.embedding"
                    " FROM rag_documents d"
                    " WHERE (d.organization_id=%s OR d.organization_id IS NULL) AND d.embedding_profile=%s"
                    " AND NOT EXISTS (SELECT 1 FROM rag_document_chunks c WHERE c.document_id=d.id AND c.document_version=d.version)"
                    ") SELECT id,source,version,content,chunk_index,metadata,"
                    " 1-(candidate_embedding <=> %s::vector) AS score FROM candidates"
                    " ORDER BY candidate_embedding <=> %s::vector LIMIT %s",
                    (organization_id, self.embeddings.profile(), organization_id,
                     self.embeddings.profile(), embedding, embedding, top_k),
                )
            else:
                cursor.execute(
                    "WITH candidates AS ("
                    " SELECT d.id::text AS id,d.source,d.version,c.content,c.chunk_index,"
                    " d.metadata_json AS metadata,c.embedding AS candidate_embedding"
                    " FROM rag_document_chunks c JOIN rag_documents d ON d.id=c.document_id"
                    " WHERE d.organization_id IS NULL AND c.embedding_profile=%s AND c.document_version=d.version"
                    " UNION ALL"
                    " SELECT d.id::text,d.source,d.version,d.content,-1,d.metadata_json,d.embedding"
                    " FROM rag_documents d WHERE d.organization_id IS NULL AND d.embedding_profile=%s"
                    " AND NOT EXISTS (SELECT 1 FROM rag_document_chunks c WHERE c.document_id=d.id AND c.document_version=d.version)"
                    ") SELECT id,source,version,content,chunk_index,metadata,"
                    " 1-(candidate_embedding <=> %s::vector) AS score FROM candidates"
                    " ORDER BY candidate_embedding <=> %s::vector LIMIT %s",
                    (self.embeddings.profile(), self.embeddings.profile(), embedding, embedding, top_k),
                )
            return list(cursor.fetchall())

    # 返回模型可用的参考文本及前端可展示的来源，让生成结果可以回溯到原资料。
    def retrieve(self, organization_id: str, query: str, *, query_vector: list[float] | None = None) -> tuple[str,dict]:
        profile=self.embeddings.profile()
        try:
            matches = (self.search(organization_id or None, query, 4) if query_vector is None
                       else self.search(organization_id or None, query, 4, query_vector=query_vector))
            results = [item for item in matches if float(item.get("score") or 0) > 0.05]
        except Exception:
            return "",{"retrieval_status":"unavailable","sources":[],"embedding_profile":profile}
        sources=[{"id":item["id"],"source":item["source"],"version":item["version"],"chunk_index":item.get("chunk_index",-1),"excerpt":item["content"][:240],"score":float(item.get("score") or 0)} for item in results]
        context="\n\n".join(f"[资料 {item['id']} v{item['version']}：{item['source']}]\n{item['content'][:1800]}" for item in results)
        return context,{"retrieval_status":"used" if sources else "empty","sources":sources,"embedding_profile":profile}

    def retrieve_reference(self, document: ReferenceDocument, query: str) -> tuple[str, list[dict], list[float] | None]:
        """Rank passages from this upload in memory, without indexing them in pgvector."""
        chunks = split_document(document.content, chunk_size=650, overlap=90)
        if not chunks:
            return "", [], None

        query_vector, *vectors = self.embeddings.create_many([query, *chunks])
        query_norm = math.hypot(*query_vector)

        def similarity(vector: list[float]) -> float:
            norm = query_norm * math.hypot(*vector)
            if not norm:
                return 0.0
            return sum(left * right for left, right in zip(query_vector, vector, strict=True)) / norm

        # The chosen document is relevant by intent. Keep source order for tied scores.
        ranked = sorted(enumerate(vectors), key=lambda pair: max(0, similarity(pair[1])), reverse=True)[:4]
        sources = [
            {"id": f"attachment:{index}", "kind": "attachment", "source": document.filename,
             "chunk_index": index, "excerpt": chunks[index]}
            for index, _ in sorted(ranked)
        ]
        context = "\n\n".join(f"[附件片段 {source['chunk_index'] + 1}]\n{source['excerpt']}" for source in sources)
        return context, sources, query_vector

    def context(self,organization_id: str,query: str) -> str:
        return self.retrieve(organization_id,query)[0]
