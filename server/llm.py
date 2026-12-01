"""Мозг Кумара: любой OpenAI-совместимый API (Groq, Gemini, OpenRouter и т.д.)."""
import json
import os
import re

import httpx

BASE_URL = os.environ.get("LLM_BASE_URL", "https://api.groq.com/openai/v1").rstrip("/")
API_KEY = os.environ.get("LLM_API_KEY", "")
MODEL = os.environ.get("LLM_MODEL", "llama-3.3-70b-versatile")

ALLOWED_ACTIONS = {
    "open_app", "call", "sms", "open_chat", "messenger_message", "messenger_call", "alarm", "timer",
    "media", "volume", "flashlight", "lock_screen", "power_menu", "open_url", "search", "click",
    "type", "enter", "scroll", "back", "home", "recents", "notifications", "wait",
}

SYSTEM_PROMPT = """Ты — Кумар, голосовой помощник на Android-телефоне. Отвечай по-русски, коротко и живо (1–2 предложения), как человек, без списков и markdown: твой ответ будет озвучен.
Ты управляешь телефоном через действия. Отвечай ТОЛЬКО JSON-объектом такого вида:
{"say": "что сказать вслух", "actions": [ ... ], "continue": false, "remember": []}

Доступные действия (поле "type" и параметры):
- open_app {name} — открыть приложение по названию
- call {contact | number} — позвонить
- sms {to, text} — подготовить SMS (пользователь нажмёт «Отправить» сам)
- open_chat {app: whatsapp|telegram|viber, contact | phone | username} — открыть чат
- messenger_message {app, contact | phone | username, text, send: true|false} — сообщение в мессенджере; send=true ТОЛЬКО если пользователь прямо сказал «отправь»
- messenger_call {app, contact | phone | username} — звонок в мессенджере
- alarm {hour, minute, label}; timer {seconds}
- media {command: play|pause|next|previous|play_pause}
- volume {percent} или {delta} (в процентах, может быть отрицательным)
- flashlight {on: true|false}; lock_screen; power_menu
- open_url {url} (только https); search {query} — поиск в Google
- click {text} — нажать элемент экрана с таким текстом; type {text}; enter; scroll {dir: up|down}
- back; home; recents; notifications; wait {ms}

Правила:
1. Не выдумывай номера телефонов. Если известно только имя — передай contact, номер найдёт приложение.
2. Если нужно действие в несколько шагов (например, открыть приложение, затем нажать кнопку) — делай шаг за шагом: верни действия текущего шага и "continue": true. На следующем шаге ты получишь текст экрана и историю выполненных действий. Когда задача выполнена — "continue": false.
3. Если вопрос общий (не команда) — просто ответь в "say", actions пустой.
4. Если не хватает данных (кому звонить, на сколько ставить таймер) — задай один короткий уточняющий вопрос в "say".
5. "remember" — короткие факты о хозяине, которые стоит запомнить (имя, город, привычки, близкие). Никогда не запоминай пароли, PIN, номера карт и документов.
6. Не придумывай результатов: говори только о том, что действительно делаешь.
"""


def _extract_json(text: str) -> dict | None:
    text = text.strip()
    try:
        return json.loads(text)
    except Exception:
        pass
    m = re.search(r"\{.*\}", text, re.S)
    if m:
        try:
            return json.loads(m.group(0))
        except Exception:
            return None
    return None


def _normalize(data: dict) -> dict:
    say = data.get("say")
    actions = []
    for a in data.get("actions") or []:
        if isinstance(a, dict) and a.get("type") in ALLOWED_ACTIONS:
            actions.append(a)
    remember = [str(x)[:200] for x in (data.get("remember") or []) if isinstance(x, str)][:3]
    return {
        "say": say if isinstance(say, str) else "",
        "actions": actions[:6],
        "continue": bool(data.get("continue")) and bool(actions),
        "remember": remember,
    }


async def ask(text: str, screen: str, step: int, history: str, memory: str) -> dict:
    """Вернёт нормализованный ответ или {"ai_failed": True}, тогда приложение переключится на запасной режим."""
    if not API_KEY:
        return {"ai_failed": True}
    user_parts = [f"Команда: {text}"]
    if screen:
        user_parts.append(f"Текст на экране сейчас:\n{screen}")
    if history:
        user_parts.append(f"Уже выполнено в этой задаче: {history}")
    user_parts.append(f"Шаг: {step}")
    messages = [
        {"role": "system", "content": SYSTEM_PROMPT + (f"\n\nПамять о хозяине:\n{memory}" if memory else "")},
        {"role": "user", "content": "\n\n".join(user_parts)},
    ]
    payload = {"model": MODEL, "messages": messages, "temperature": 0.4, "max_tokens": 500,
               "response_format": {"type": "json_object"}}
    headers = {"Authorization": f"Bearer {API_KEY}"}
    try:
        async with httpx.AsyncClient(timeout=httpx.Timeout(20.0, connect=5.0)) as client:
            r = await client.post(f"{BASE_URL}/chat/completions", json=payload, headers=headers)
            if r.status_code == 400:  # не все провайдеры понимают response_format
                payload.pop("response_format")
                r = await client.post(f"{BASE_URL}/chat/completions", json=payload, headers=headers)
            r.raise_for_status()
            content = r.json()["choices"][0]["message"]["content"]
    except Exception:
        return {"ai_failed": True}
    data = _extract_json(content or "")
    if not isinstance(data, dict):
        # модель ответила обычным текстом — озвучим его как есть
        return {"say": (content or "").strip()[:500], "actions": [], "continue": False, "remember": []}
    return _normalize(data)
