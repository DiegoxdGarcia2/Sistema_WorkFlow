import json
import os
from types import SimpleNamespace
import httpx
# pyrefly: ignore [missing-import]
from dotenv import load_dotenv
# pyrefly: ignore [missing-import]
from groq import Groq
# pyrefly: ignore [missing-import]
try:
    from elevenlabs import ElevenLabs
except Exception:
    ElevenLabs = None

load_dotenv(override=True)

AI_PROVIDER = os.getenv("AI_PROVIDER", "nvidia").lower()
NVIDIA_API_KEY = os.getenv("NVIDIA_API_KEY", "")
NVIDIA_BASE_URL = os.getenv("NVIDIA_BASE_URL", "https://integrate.api.nvidia.com/v1").rstrip("/")
NVIDIA_MODEL = os.getenv("NVIDIA_MODEL", "nvidia/nemotron-3.5-bolt-e4b")

GROQ_API_KEY = os.getenv("GROQ_API_KEY", "")
GROQ_MODEL = os.getenv("GROQ_MODEL", "openai/gpt-oss-20b")
ELEVENLABS_API_KEY = os.getenv("ELEVENLABS_API_KEY", "")
ELEVENLABS_VOICE_ID = os.getenv("ELEVENLABS_VOICE_ID", "EXAVITQu4vr4xnSDxMaL")
API_SECRET = os.getenv("AI_API_SECRET", "dev_secret_local_only")


class _NvidiaChatCompletions:
    """Cliente compatible con la interfaz chat.completions.create para NVIDIA NIM."""

    def __init__(self, api_key: str, base_url: str, timeout: float = 60.0):
        self.api_key = api_key
        self.base_url = base_url
        self.timeout = timeout

    def _headers(self) -> dict:
        return {
            "Authorization": f"Bearer {self.api_key}",
            "Content-Type": "application/json",
        }

    def create(self, **kwargs):
        url = f"{self.base_url}/chat/completions"
        stream = bool(kwargs.get("stream", False))

        if stream:
            return self._stream_request(url, kwargs)

        with httpx.Client(timeout=self.timeout) as client:
            resp = client.post(url, headers=self._headers(), json=kwargs)
            if resp.status_code >= 400:
                raise RuntimeError(f"Error code: {resp.status_code} - {resp.text}")
            data = resp.json()

        choices = []
        for c in data.get("choices", []):
            msg = c.get("message") or {}
            choices.append(
                SimpleNamespace(
                    message=SimpleNamespace(
                        content=msg.get("content") or "",
                        role=msg.get("role", "assistant"),
                    )
                )
            )
        return SimpleNamespace(choices=choices)

    def _stream_request(self, url: str, payload: dict):
        with httpx.Client(timeout=self.timeout) as client:
            with client.stream("POST", url, headers=self._headers(), json=payload) as resp:
                if resp.status_code >= 400:
                    body = resp.read().decode("utf-8", errors="replace")
                    raise RuntimeError(f"Error code: {resp.status_code} - {body}")
                for line in resp.iter_lines():
                    if not line or not line.startswith("data: "):
                        continue
                    raw = line[6:].strip()
                    if raw == "[DONE]":
                        break
                    data = json.loads(raw)
                    raw_choices = data.get("choices") or []
                    if not raw_choices:
                        continue
                    delta = raw_choices[0].get("delta") or {}
                    content = delta.get("content")
                    if content is None:
                        continue
                    yield SimpleNamespace(
                        choices=[SimpleNamespace(delta=SimpleNamespace(content=content))]
                    )


class NvidiaNimClient:
    """Wrapper ligero compatible con el uso existente de groq_client en endpoints."""

    def __init__(self, api_key: str, base_url: str = "https://integrate.api.nvidia.com/v1"):
        self.chat = SimpleNamespace(completions=_NvidiaChatCompletions(api_key, base_url))


def transcribe_audio_elevenlabs(file_name: str, file_content: bytes, language: str = "es") -> str:
    """Transcribe audio usando ElevenLabs Speech-to-Text (scribe_v1)."""
    if not ELEVENLABS_API_KEY:
        raise RuntimeError("ELEVENLABS_API_KEY no está configurada.")

    lang_map = {"es": "spa", "en": "eng", "pt": "por", "fr": "fra"}
    lang_code = lang_map.get(language, language)

    with httpx.Client(timeout=60.0) as client:
        resp = client.post(
            "https://api.elevenlabs.io/v1/speech-to-text",
            headers={"xi-api-key": ELEVENLABS_API_KEY},
            data={"model_id": "scribe_v1", "language_code": lang_code},
            files={"file": (file_name, file_content, "application/octet-stream")},
        )
        if resp.status_code >= 400:
            raise RuntimeError(f"ElevenLabs STT error {resp.status_code}: {resp.text}")
        return (resp.json().get("text") or "").strip()


# Cliente nativo de Groq (solo si se provee GROQ_API_KEY, útil para fallback Whisper)
raw_groq_client = None
if GROQ_API_KEY:
    try:
        raw_groq_client = Groq(api_key=GROQ_API_KEY)
    except Exception:
        pass

# Selección del proveedor LLM principal (prioriza NVIDIA cuando está configurado)
ACTIVE_PROVIDER = "none"
groq_client = None

if AI_PROVIDER == "nvidia" and NVIDIA_API_KEY:
    groq_client = NvidiaNimClient(api_key=NVIDIA_API_KEY, base_url=NVIDIA_BASE_URL)
    GROQ_MODEL = NVIDIA_MODEL
    ACTIVE_PROVIDER = "nvidia"
elif raw_groq_client is not None:
    groq_client = raw_groq_client
    ACTIVE_PROVIDER = "groq"
elif NVIDIA_API_KEY:
    groq_client = NvidiaNimClient(api_key=NVIDIA_API_KEY, base_url=NVIDIA_BASE_URL)
    GROQ_MODEL = NVIDIA_MODEL
    ACTIVE_PROVIDER = "nvidia"

el_client = None
if ElevenLabs and ELEVENLABS_API_KEY and ELEVENLABS_API_KEY != "your_key_here":
    try:
        el_client = ElevenLabs(api_key=ELEVENLABS_API_KEY)
    except Exception:
        pass
