"""Нейроголос Silero v4 (русский, бесплатно, на CPU) -> потоковый MP3 через ffmpeg."""
import asyncio
import os
import re
import subprocess
import threading
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor

SPEAKER = os.environ.get("TTS_SPEAKER", "aidar")  # aidar, eugene — мужские; baya, kseniya, xenia — женские
SAMPLE_RATE = 24000
MODEL_URL = "https://models.silero.ai/models/tts/ru/v4_ru.pt"
MODEL_PATH = os.path.join(os.environ.get("DATA_DIR", "data"), "v4_ru.pt")
WORKERS = int(os.environ.get("TTS_WORKERS", "2"))

_pool = ThreadPoolExecutor(max_workers=WORKERS)
_model = None
_model_lock = threading.Lock()
_cache: "OrderedDict[str, bytes]" = OrderedDict()  # короткие фразы («Слушаю», «Готово») отдаём мгновенно
_cache_lock = threading.Lock()

try:
    from num2words import num2words
except Exception:  # без библиотеки цифры будут пропущены
    num2words = None

_TRANSLIT = {
    "a": "а", "b": "б", "c": "к", "d": "д", "e": "е", "f": "ф", "g": "г", "h": "х", "i": "и", "j": "дж",
    "k": "к", "l": "л", "m": "м", "n": "н", "o": "о", "p": "п", "q": "к", "r": "р", "s": "с", "t": "т",
    "u": "у", "v": "в", "w": "в", "x": "кс", "y": "й", "z": "з",
}


_BRANDS = {
    "youtube": "ютуб", "whatsapp": "вотсап", "telegram": "телеграм", "google": "гугл", "viber": "вайбер",
    "instagram": "инстаграм", "tiktok": "тикток", "spotify": "спотифай", "chrome": "хром", "gmail": "джимейл",
    "wifi": "вай-фай", "bluetooth": "блютуз", "sms": "эсэмэс", "ok": "окей", "android": "андроид",
    "facebook": "фейсбук", "netflix": "нетфликс", "yandex": "яндекс", "maps": "мэпс", "wi": "вай", "fi": "фай",
}


def _latin_to_ru(word: str) -> str:
    known = _BRANDS.get(word.lower())
    return known if known else "".join(_TRANSLIT.get(c.lower(), "") for c in word)


def load_model():
    global _model
    with _model_lock:
        if _model is not None:
            return _model
        import torch

        torch.set_num_threads(max(1, int(os.environ.get("TORCH_THREADS", "2"))))
        os.makedirs(os.path.dirname(MODEL_PATH), exist_ok=True)
        if not os.path.exists(MODEL_PATH):
            torch.hub.download_url_to_file(MODEL_URL, MODEL_PATH)
        model = torch.package.PackageImporter(MODEL_PATH).load_pickle("tts_models", "model")
        model.to("cpu")
        _model = model
        return _model


def clean_text(text: str) -> str:
    t = text.replace("\n", " ")
    if num2words:
        t = re.sub(r"\d+", lambda m: num2words(int(m.group(0)), lang="ru") if len(m.group(0)) < 10 else "", t)
    t = re.sub(r"[A-Za-z]+", lambda m: _latin_to_ru(m.group(0)), t)
    t = re.sub(r"[^а-яА-ЯёЁ\s,.!?:;\-—…]", " ", t)
    return re.sub(r"\s+", " ", t).strip()


def split_text(text: str, limit: int = 220) -> list[str]:
    sentences = [s for s in re.split(r"(?<=[.!?…])\s+", text) if s]
    chunks: list[str] = []
    cur = ""
    for i, s in enumerate(sentences):
        # первое предложение — отдельный короткий кусок, чтобы звук начинался как можно раньше
        if i == 0 and len(s) <= 120:
            chunks.append(s)
            continue
        if cur and len(cur) + len(s) + 1 > limit:
            chunks.append(cur)
            cur = s
        else:
            cur = f"{cur} {s}".strip()
        while len(cur) > limit:  # очень длинное предложение режем по запятой/пробелу
            cut = max(cur.rfind(",", 0, limit), cur.rfind(" ", 0, limit))
            cut = cut if cut > 40 else limit
            chunks.append(cur[:cut].strip())
            cur = cur[cut:].lstrip(" ,")
    if cur:
        chunks.append(cur)
    return [c for c in chunks if re.search(r"[а-яА-ЯёЁ]", c)]


def _synth_mp3(chunk: str) -> bytes:
    key = chunk.lower()
    cacheable = len(chunk) <= 90
    if cacheable:
        with _cache_lock:
            if key in _cache:
                _cache.move_to_end(key)
                return _cache[key]
    model = load_model()
    audio = model.apply_tts(text=chunk, speaker=SPEAKER, sample_rate=SAMPLE_RATE, put_accent=True, put_yo=True)
    pcm = (audio.clamp(-1, 1) * 32767).short().numpy().tobytes()
    proc = subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-f", "s16le", "-ar", str(SAMPLE_RATE), "-ac", "1", "-i", "pipe:0",
         "-f", "mp3", "-write_xing", "0", "-b:a", "64k", "pipe:1"],
        input=pcm, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30,
    )
    if proc.returncode != 0 or not proc.stdout:
        raise RuntimeError("ffmpeg: " + proc.stderr.decode(errors="ignore")[:200])
    if cacheable:
        with _cache_lock:
            _cache[key] = proc.stdout
            while len(_cache) > 200:
                _cache.popitem(last=False)
    return proc.stdout


async def stream(text: str):
    """Возвращает (первый MP3-кусок, асинхронный генератор остальных). Ошибка в первом куске -> исключение до начала ответа."""
    chunks = split_text(clean_text(text)[:900])
    if not chunks:
        raise ValueError("нечего озвучивать")
    loop = asyncio.get_running_loop()
    tasks = [loop.run_in_executor(_pool, _synth_mp3, c) for c in chunks]  # все куски синтезируются параллельно
    first = await tasks[0]

    async def rest():
        for t in tasks[1:]:
            yield await t

    return first, rest()


async def warmup() -> None:
    loop = asyncio.get_running_loop()
    await loop.run_in_executor(_pool, _synth_mp3, "Слушаю.")
