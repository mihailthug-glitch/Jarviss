"""Сервер Кумара: регистрация/вход по логину и паролю, ИИ (/jarvis) и нейроголос (/jarvis_tts*).

Запуск:  uvicorn main:app --host 0.0.0.0 --port 8000
"""
import asyncio
import os
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.responses import JSONResponse, Response, StreamingResponse
from pydantic import BaseModel, Field

import auth
import llm
import tts
from ratelimit import limiter

ALLOW_REGISTRATION = os.environ.get("ALLOW_REGISTRATION", "true").lower() == "true"


@asynccontextmanager
async def lifespan(_: FastAPI):
    auth.init_db()
    if os.environ.get("TTS_PRELOAD", "true").lower() == "true":
        async def _warm():
            try:
                await tts.warmup()
            except Exception as e:  # сервер работает и без голоса: приложение возьмёт системный
                print("TTS warmup failed:", e)
        asyncio.create_task(_warm())
    yield


app = FastAPI(title="Kumar server", lifespan=lifespan)


def client_ip(request: Request) -> str:
    fwd = request.headers.get("x-forwarded-for", "")
    return fwd.split(",")[0].strip() if fwd else (request.client.host if request.client else "?")


def err(status: int, msg: str) -> JSONResponse:
    return JSONResponse({"ok": False, "msg": msg}, status_code=status)


# ---------- здоровье (клиент прогревает соединение запросом HEAD /) ----------
@app.api_route("/", methods=["GET", "HEAD"])
def root():
    return {"ok": True, "service": "kumar"}


# ---------- авторизация ----------
class Credentials(BaseModel):
    username: str = Field(min_length=1, max_length=64)
    password: str = Field(min_length=1, max_length=128)


class RefreshBody(BaseModel):
    refresh_token: str = Field(min_length=10, max_length=200)


@app.post("/auth/register")
def register(body: Credentials, request: Request):
    if not ALLOW_REGISTRATION:
        return err(403, "Регистрация закрыта администратором")
    if not limiter.allow(f"reg:{client_ip(request)}", 5, 3600):
        return err(429, "Слишком много регистраций с этого адреса. Попробуй позже.")
    username = body.username.strip().lower()
    problem = auth.validate_credentials(username, body.password)
    if problem:
        return err(400, problem)
    user_id = auth.create_user(username, body.password)
    if user_id is None:
        return err(409, "Этот логин уже занят")
    return auth.issue_tokens(user_id)


@app.post("/auth/login")
def login(body: Credentials, request: Request):
    username = body.username.strip().lower()
    if not limiter.allow(f"login:{client_ip(request)}", 20, 600) or not limiter.allow(f"loginu:{username}", 10, 600):
        return err(429, "Слишком много попыток входа. Подожди несколько минут.")
    user_id = auth.verify_user(username, body.password)
    if user_id is None:
        return err(401, "Неверный логин или пароль")
    return auth.issue_tokens(user_id)


@app.post("/auth/refresh")
def refresh(body: RefreshBody, request: Request):
    if not limiter.allow(f"refresh:{client_ip(request)}", 60, 600):
        return err(429, "Слишком много запросов")
    tokens = auth.refresh_tokens(body.refresh_token)
    if tokens is None:
        return err(401, "Сессия истекла, войди заново")
    return tokens


@app.post("/auth/logout")
def logout(body: RefreshBody):
    auth.revoke(body.refresh_token)
    return {"ok": True}


def current_user(authorization: str = Header(default="")) -> int:
    token = authorization[7:].strip() if authorization.lower().startswith("bearer ") else ""
    user_id = auth.verify_access(token) if token else None
    if user_id is None:
        raise HTTPException(status_code=401, detail="Требуется вход")
    return user_id


@app.exception_handler(HTTPException)
async def http_error(_: Request, exc: HTTPException):
    return JSONResponse({"ok": False, "msg": str(exc.detail), "say": ""}, status_code=exc.status_code)


# ---------- ИИ ----------
class AskBody(BaseModel):
    text: str = Field(max_length=2000)
    screen: str = Field(default="", max_length=1800)
    step: int = Field(default=0, ge=0, le=5)
    history: str = Field(default="", max_length=1000)
    memory: str = Field(default="", max_length=2400)


@app.post("/jarvis")
async def jarvis(body: AskBody, user_id: int = Depends(current_user)):
    if not limiter.allow(f"ask:{user_id}", 40, 60):
        return JSONResponse({"say": "Слишком много запросов подряд, подожди минутку."}, status_code=429)
    return await llm.ask(body.text, body.screen, body.step, body.history, body.memory)


# ---------- голос ----------
class TtsBody(BaseModel):
    text: str = Field(min_length=1, max_length=900)


@app.post("/jarvis_tts_stream")
async def jarvis_tts_stream(body: TtsBody, user_id: int = Depends(current_user)):
    if not limiter.allow(f"tts:{user_id}", 90, 60):
        return err(429, "Слишком много запросов озвучки")
    try:
        first, rest = await tts.stream(body.text)
    except Exception as e:
        return err(503, f"Озвучка недоступна: {e}")

    async def body_gen():
        yield first
        async for chunk in rest:
            yield chunk

    return StreamingResponse(body_gen(), media_type="audio/mpeg")


@app.post("/jarvis_tts")
async def jarvis_tts(body: TtsBody, user_id: int = Depends(current_user)):
    if not limiter.allow(f"tts:{user_id}", 90, 60):
        return err(429, "Слишком много запросов озвучки")
    try:
        first, rest = await tts.stream(body.text)
        data = first + b"".join([c async for c in rest])
    except Exception as e:
        return err(503, f"Озвучка недоступна: {e}")
    return Response(data, media_type="audio/mpeg")


# ---------- Messenger (в этой версии сервера не реализован) ----------
@app.post("/jarvis/messenger")
@app.post("/jarvis/messenger/ws-ticket")
async def messenger_stub(_: int = Depends(current_user)):
    return err(501, "Мессенджер Kumar не включён на этом сервере")
