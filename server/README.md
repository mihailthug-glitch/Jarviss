# Сервер Кумара

FastAPI-сервер для приложения: регистрация и вход, ИИ-ответы, нейроголос.

| Эндпоинт | Назначение |
|---|---|
| `POST /auth/register`, `/auth/login` | логин + пароль → access- и refresh-токены |
| `POST /auth/refresh`, `/auth/logout` | обновление и отзыв сессии |
| `POST /jarvis` | команда → `{say, actions, continue, remember}` (бесплатная LLM) |
| `POST /jarvis_tts_stream`, `/jarvis_tts` | озвучка Silero v4, потоковый MP3 |

## 1. Бесплатный ключ LLM

Любой OpenAI-совместимый API. Самый быстрый бесплатный вариант — [Groq](https://console.groq.com) (ключ создаётся за минуту). Альтернативы (Gemini, OpenRouter) и их настройки — в `.env.example`. Бесплатные лимиты общие на всех пользователей сервера; ограничение частоты на пользователя уже встроено.

## 2. Запуск

```bash
cd server
cp .env.example .env        # впиши LLM_API_KEY
docker build -t kumar-server .
docker run -d --name kumar --restart unless-stopped -p 8000:8000 \
  --env-file .env -v kumar-data:/data kumar-server
```

Без Docker: `pip install torch --index-url https://download.pytorch.org/whl/cpu && pip install -r requirements.txt`, установи `ffmpeg`, затем `uvicorn main:app --port 8000`.

Первый старт скачивает модель Silero (~60 МБ) в `DATA_DIR`. Для комфортной скорости нужен сервер от 2 vCPU и 2 ГБ RAM.

## 3. HTTPS (обязательно)

Приложение принимает только `https://`. Поставь перед сервером HTTPS-прокси: Caddy (`your.domain { reverse_proxy localhost:8000 }`), Nginx или Cloudflare Tunnel. Затем впиши адрес в приложении (поле «HTTPS адрес сервера») или поменяй `DEFAULT_SERVER_URL` в `Brain.kt` и `MainActivity.kt`, чтобы он был по умолчанию у всех пользователей.

## Безопасность

- Пароли — scrypt; токены подписаны HMAC; refresh-токены хранятся в базе только в виде хеша и обновляются при каждом использовании.
- Ограничения: 5 регистраций в час с адреса, 10 попыток входа за 10 минут на логин, 40 запросов к ИИ в минуту на пользователя.
- `ALLOW_REGISTRATION=false` закрывает регистрацию, когда нужные люди уже зарегистрированы.
- Данные (SQLite и секрет подписи) лежат в `DATA_DIR` (`/data` в Docker): делай резервную копию этого тома.
- Сброса пароля нет — для него нужна почта.
