# 注册 FastAPI 健康检查、规划、草案、嵌入和检索入口及内部令牌校验。

import hmac

import psycopg
from fastapi import Depends, FastAPI, Header, HTTPException
from .config import settings
from .chunker import split_document
from .llm import AiEngine
from .models import (ChunkEmbedResponse, ChunkRequest, EmbeddedChunk,
                     EmbedRequest, PlanRequest, RagSearchRequest, RecapRequest,
                     ReplyRequest, WorkRequest)
from .rag import RagStore

app = FastAPI(
    title="Activity Assistant AI Service",
    description="Internal-only AI, Agent reasoning, and pgvector RAG service",
    docs_url=None,
    redoc_url=None,
)
engine = AiEngine()
rag = RagStore()


def require_internal_token(x_internal_token: str = Header(default="")) -> None:
    if not hmac.compare_digest(x_internal_token, settings.ai_internal_token):
        raise HTTPException(status_code=401, detail="invalid internal token")


@app.get("/health")
def health():
    return {"status": "ok", "service": "ai"}


@app.get("/health/ready")
def ready():
    url = settings.database_url.replace("postgresql+psycopg://", "postgresql://")
    with psycopg.connect(url) as connection, connection.cursor() as cursor:
        cursor.execute("SELECT 1")
        cursor.fetchone()
    return {"status": "ready", "database": "ok", "rag": "pgvector"}


# 先取知识库或附件中的相关片段，再交给模型生成策划，并随结果返回检索依据。
@app.post("/internal/ai/plan", dependencies=[Depends(require_internal_token)])
def plan(body: PlanRequest):
    if body.reference_document is None:
        context, evidence = rag.retrieve(body.organization_id, body.raw_input)
        result = engine.plan(body.raw_input, body.available_assignees, context).model_dump()
    else:
        try:
            reference_context, sources, query_vector = rag.retrieve_reference(body.reference_document, body.raw_input)
        except Exception as exc:
            raise HTTPException(status_code=503, detail="参考文档检索暂时不可用") from exc
        # 复用参考文档排序时算出的查询向量，再检索组织知识库。
        context, evidence = rag.retrieve(body.organization_id, body.raw_input, query_vector=query_vector)
        result = engine.plan(body.raw_input, body.available_assignees, context, reference_context).model_dump()
        if sources:
            evidence["sources"] = sources + evidence["sources"]
            evidence["retrieval_status"] = "used"
    result["generation"].update(evidence)
    return result


@app.post("/internal/ai/analyze-work-request", dependencies=[Depends(require_internal_token)])
def analyze(body: WorkRequest):
    context,evidence = rag.retrieve(body.organization_id,body.raw_input)
    result=engine.analyze(body.raw_input,body.class_context,context).model_dump()
    result["generation"].update(evidence)
    return result


@app.post("/internal/ai/recap", dependencies=[Depends(require_internal_token)])
def recap(body: RecapRequest):
    return engine.recap_result(body.activity_title,body.stats,body.task_summary)


@app.post("/internal/ai/reply", dependencies=[Depends(require_internal_token)])
def reply(body: ReplyRequest):
    context = rag.context(body.organization_id, body.message)
    return {"reply": engine.reply(body.message, body.activity_context, context)}


@app.post("/internal/ai/chunk", dependencies=[Depends(require_internal_token)])
def chunk(body: ChunkRequest):
    """把完整文档切分成适合向量检索的小片段。"""

    chunks = split_document(
        content=body.content,
        chunk_size=body.chunk_size,
        overlap=body.overlap,
    )

    return {
        "chunks": chunks,
        "count": len(chunks),
    }


@app.post(
    "/internal/ai/chunk-embed",
    response_model=ChunkEmbedResponse,
    dependencies=[Depends(require_internal_token)],
)
def chunk_embed(body: ChunkRequest) -> ChunkEmbedResponse:
    """Split one document and generate an embedding for every resulting chunk."""
    chunks = split_document(
        content=body.content,
        chunk_size=body.chunk_size,
        overlap=body.overlap,
    )
    vectors = rag.embeddings.create_many(chunks)

    # 按原文顺序绑定片段与向量。返回数量不一致时，严格配对会直接报错。
    embedded_chunks = [
        EmbeddedChunk(
            chunk_index=index,
            content=content,
            embedding=vector,
        )
        for index, (content, vector) in enumerate(zip(chunks, vectors, strict=True))
    ]

    return ChunkEmbedResponse(
        embedding_profile=rag.embeddings.profile(),
        chunks=embedded_chunks,
    )


@app.post("/internal/ai/embed", dependencies=[Depends(require_internal_token)])
def embed(body: EmbedRequest):
    return {"embedding": rag.embeddings.create(body.text), "embedding_profile":rag.embeddings.profile()}


@app.post("/internal/rag/search", dependencies=[Depends(require_internal_token)])
def search(body: RagSearchRequest):
    try:
        results=[r for r in rag.search(body.organization_id,body.query,body.top_k) if float(r.get("score") or 0)>0.05]
        return {"results":results,"retrieval_status":"used" if results else "empty","embedding_profile":rag.embeddings.profile()}
    except Exception:
        return {"results":[],"retrieval_status":"unavailable","embedding_profile":rag.embeddings.profile()}
