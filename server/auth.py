"""Регистрация, вход и токены. Только стандартная библиотека: scrypt для паролей, HMAC для access-токенов."""
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import time
from contextlib import contextmanager

DATA_DIR = os.environ.get("DATA_DIR", "data")
DB_PATH = os.path.join(DATA_DIR, "kumar.db")
ACCESS_TTL = 3600                # access-токен живёт 1 час
REFRESH_TTL = 90 * 24 * 3600     # refresh-токен — 90 дней, при каждом обновлении выдаётся новый

USERNAME_RE = re.compile(r"^[a-z0-9_.\-]{3,32}$")


def _secret() -> bytes:
    env = os.environ.get("AUTH_SECRET", "").strip()
    if env:
        return env.encode()
    os.makedirs(DATA_DIR, exist_ok=True)
    path = os.path.join(DATA_DIR, "auth_secret.key")
    if not os.path.exists(path):
        with open(path, "w") as f:
            f.write(secrets.token_urlsafe(48))
        os.chmod(path, 0o600)
    with open(path) as f:
        return f.read().strip().encode()


SECRET = _secret()


@contextmanager
def db():
    os.makedirs(DATA_DIR, exist_ok=True)
    con = sqlite3.connect(DB_PATH, timeout=10)
    con.row_factory = sqlite3.Row
    try:
        con.execute("PRAGMA journal_mode=WAL")
        yield con
        con.commit()
    finally:
        con.close()


def init_db() -> None:
    with db() as con:
        con.executescript(
            """
            CREATE TABLE IF NOT EXISTS users(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                username TEXT UNIQUE NOT NULL,
                pw_hash TEXT NOT NULL,
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS refresh_tokens(
                token_hash TEXT PRIMARY KEY,
                user_id INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                revoked INTEGER NOT NULL DEFAULT 0
            );
            CREATE INDEX IF NOT EXISTS idx_refresh_user ON refresh_tokens(user_id);
            """
        )


# ---------- пароли ----------
def _b64(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def _unb64(s: str) -> bytes:
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    n, r, p = 2 ** 14, 8, 1
    h = hashlib.scrypt(password.encode(), salt=salt, n=n, r=r, p=p, dklen=32)
    return f"scrypt${n}${r}${p}${_b64(salt)}${_b64(h)}"


def check_password(password: str, stored: str) -> bool:
    try:
        _, n, r, p, salt, h = stored.split("$")
        calc = hashlib.scrypt(password.encode(), salt=_unb64(salt), n=int(n), r=int(r), p=int(p), dklen=32)
        return hmac.compare_digest(calc, _unb64(h))
    except Exception:
        return False


_DUMMY_HASH = hash_password("dummy-password-for-timing")


def validate_credentials(username: str, password: str) -> str | None:
    """Вернёт текст ошибки или None, если всё в порядке."""
    if not USERNAME_RE.match(username):
        return "Логин: 3–32 символа, только латиница, цифры и . _ -"
    if len(password) < 8:
        return "Пароль должен быть не короче 8 символов"
    if len(password) > 128:
        return "Пароль слишком длинный"
    if password.lower() == username:
        return "Пароль не должен совпадать с логином"
    return None


# ---------- пользователи ----------
def create_user(username: str, password: str) -> int | None:
    """id нового пользователя или None, если логин занят."""
    try:
        with db() as con:
            cur = con.execute(
                "INSERT INTO users(username, pw_hash, created_at) VALUES(?,?,?)",
                (username, hash_password(password), int(time.time())),
            )
            return cur.lastrowid
    except sqlite3.IntegrityError:
        return None


def verify_user(username: str, password: str) -> int | None:
    with db() as con:
        row = con.execute("SELECT id, pw_hash FROM users WHERE username=?", (username,)).fetchone()
    if row is None:
        check_password(password, _DUMMY_HASH)  # выравниваем время ответа
        return None
    return row["id"] if check_password(password, row["pw_hash"]) else None


# ---------- токены ----------
def _sign(payload: str) -> str:
    return _b64(hmac.new(SECRET, payload.encode(), hashlib.sha256).digest())


def make_access(user_id: int) -> str:
    payload = _b64(json.dumps({"sub": user_id, "exp": int(time.time()) + ACCESS_TTL}).encode())
    return f"kv2.{payload}.{_sign(payload)}"


def verify_access(token: str) -> int | None:
    try:
        prefix, payload, sig = token.split(".")
        if prefix != "kv2" or not hmac.compare_digest(sig, _sign(payload)):
            return None
        data = json.loads(_unb64(payload))
        return int(data["sub"]) if data["exp"] > time.time() else None
    except Exception:
        return None


def _hash_refresh(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


def issue_tokens(user_id: int) -> dict:
    refresh = secrets.token_urlsafe(32)
    with db() as con:
        con.execute(
            "INSERT INTO refresh_tokens(token_hash, user_id, expires_at) VALUES(?,?,?)",
            (_hash_refresh(refresh), user_id, int(time.time()) + REFRESH_TTL),
        )
        con.execute("DELETE FROM refresh_tokens WHERE expires_at < ? OR revoked=1", (int(time.time()),))
    return {"ok": True, "access_token": make_access(user_id), "refresh_token": refresh, "expires_in": ACCESS_TTL}


def refresh_tokens(refresh: str) -> dict | None:
    h = _hash_refresh(refresh)
    with db() as con:
        row = con.execute("SELECT user_id, expires_at, revoked FROM refresh_tokens WHERE token_hash=?", (h,)).fetchone()
        if row is None or row["revoked"] or row["expires_at"] < time.time():
            return None
        con.execute("UPDATE refresh_tokens SET revoked=1 WHERE token_hash=?", (h,))
        user_id = row["user_id"]
    return issue_tokens(user_id)


def revoke(refresh: str) -> None:
    with db() as con:
        con.execute("UPDATE refresh_tokens SET revoked=1 WHERE token_hash=?", (_hash_refresh(refresh),))
