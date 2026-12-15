"""
Advanced WhatsApp - Servicio de Inteligencia Artificial (AIService)
=========================================================
Conexión con APIs de LLM: Google Gemini, Groq Cloud, OpenAI y Anthropic (Claude).
Arquitectura sincronizada y compatible con MAGNETO.
"""

import os
import re
import time
import requests
from typing import List, Dict, Optional, Any

from app.config import load_app_config
from app.ai import usage

ANTHROPIC_API = "https://api.anthropic.com/v1"
ANTHROPIC_VERSION = "2023-06-01"
ANTHROPIC_FALLBACK_MODELS = ["claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5", "claude-fable-5-1"]

# Visión: orden de respaldo y modelos que sabemos que leen imágenes (Groq/OpenAI mezclan modelos de solo texto)
VISION_ORDER = ["gemini", "openai", "anthropic", "groq"]
VISION_OPENAI_HINTS = ("gpt-4o", "gpt-4.1", "gpt-4-turbo", "gpt-5", "o4", "gpt-4-vision")
VISION_GROQ_HINTS = ("llama-4", "vision", "scout", "maverick")
GROQ_VISION_MODEL = "meta-llama/llama-4-scout-17b-16e-instruct"

# Claves de API con formato conocido (OpenAI/Anthropic sk-..., Groq gsk_..., Google AIza...): nunca deben llegar a logs ni a la UI
_KEY_PATTERN = re.compile(r"(?<![A-Za-z0-9])(?:sk-[A-Za-z0-9_-]{10,}|gsk_[A-Za-z0-9]{10,}|AIza[A-Za-z0-9_-]{20,})")


def _redact(text: Any) -> str:
    """Texto de un error sin claves de API."""
    return _KEY_PATTERN.sub("[clave oculta]", str(text))


class AIService:
    """
    Servicio unificado de IA para Advanced WhatsApp.
    Maneja la conexión con las APIs de Google Gemini, Groq Cloud y OpenAI,
    descubrimiento dinámico de modelos, fallback automático y pruebas de conexión.
    """

    def __init__(self, config=None):
        self.config = config if config is not None else load_app_config()
        self._gemini_configured = False
        self._last_gemini_key = None

    def reload_config(self, new_config=None):
        """Recarga la configuración desde disco o desde un objeto provisto."""
        self.config = new_config if new_config is not None else load_app_config()
        self._gemini_configured = False

    def is_enabled(self) -> bool:
        """Indica si la IA está habilitada globalmente en la configuración."""
        return self.config.getboolean("IA", "enabled", fallback=True)

    def _ensure_gemini(self, custom_key: Optional[str] = None) -> bool:
        """
        Configura google.generativeai de manera lazy con la API Key configurada.
        Utiliza el transporte 'rest' para máxima compatibilidad en Windows.
        """
        api_key = (custom_key or self.config.get("GEMINI", "api_key", fallback="")).strip()
        if not api_key:
            return False

        if self._gemini_configured and self._last_gemini_key == api_key:
            return True

        try:
            import google.generativeai as genai
            genai.configure(api_key=api_key, transport="rest")
            self._gemini_configured = True
            self._last_gemini_key = api_key
            return True
        except Exception as e:
            print(f"[AIService] Error configurando Gemini: {_redact(e)}")
            return False

    def _format_error(self, provider: str, error: Any, model_name: str) -> str:
        """Formatea los errores típicos de API de forma comprensible para el usuario."""
        err_str = _redact(error)

        low = err_str.lower()
        if "429" in err_str or "quota" in low or "rate limit" in low or "rate_limit" in low:
            msg = f"⚠️ Cuota excedida en {provider} ({model_name}).\n"
            msg += "Se ha alcanzado el límite de peticiones o tokens de tu plan."
            if "retry" in err_str.lower():
                match = re.search(r"after (\d+\.?\d*)s|in (\d+\.?\d*)s", err_str.lower())
                if match:
                    sec = match.group(1) or match.group(2)
                    msg += f"\nSugerencia: Reintenta en {float(sec):.0f} segundos o cambia de modelo/proveedor."
            return msg

        if "401" in err_str or "unauthorized" in low or "api key" in low or "api_key_invalid" in low:
            return f"❌ Error de autenticación en {provider}.\nLa API Key configurada es inválida o expiró. Verifícala en Configuración."

        if "404" in err_str or "not_found" in err_str.lower() or "not exist" in err_str.lower():
            return f"⚠️ Modelo no encontrado en {provider} ({model_name}).\nEl modelo puede haber sido discontinuado o no está disponible en tu cuenta."

        if "timeout" in err_str.lower():
            return f"⏳ Tiempo de espera agotado con {provider}. La conexión está lenta o el servicio está saturado."

        return f"Error conectando con {provider} ({model_name}):\n{err_str[:250]}"

    # ─── DESCUBRIMIENTO DINÁMICO DE MODELOS ────────────────────────────────────

    def get_gemini_models(self, custom_key: Optional[str] = None) -> List[str]:
        """Obtiene la lista de modelos activos en Google Gemini."""
        fallback_gemini = [
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-3.7-flash",
            "gemini-3.5-flash",
            "gemini-2.5-pro",
            "gemini-flash-latest"
        ]

        if not self._ensure_gemini(custom_key):
            return fallback_gemini

        try:
            import google.generativeai as genai
            raw_models = []
            for m in genai.list_models():
                if "generateContent" in getattr(m, "supported_generation_methods", []):
                    name = m.name.replace("models/", "")
                    raw_models.append(name)

            excluded = ["robotics", "lyria", "tts", "transcribe", "banana", "computer-use"]
            filtered = [m for m in raw_models if not any(ex in m.lower() for ex in excluded)]

            priority = [
                "gemini-2.5-flash",
                "gemini-2.5-flash-lite",
                "gemini-3.5-flash-lite",
                "gemini-3.7-flash",
                "gemini-3.5-flash",
                "gemini-2.5-pro",
                "gemini-flash-latest"
            ]

            sorted_models = []
            for p in priority:
                if p in filtered and p not in sorted_models:
                    sorted_models.append(p)
            for m in filtered:
                if m not in sorted_models:
                    sorted_models.append(m)

            return sorted_models or fallback_gemini
        except Exception as e:
            print(f"[AIService] Error obteniendo modelos de Gemini: {_redact(e)}")
            return fallback_gemini

    def get_groq_models(self, custom_key: Optional[str] = None) -> List[str]:
        """Obtiene la lista de modelos activos en Groq Cloud."""
        fallback_groq = [
            "qwen/qwen3.8-27b",
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b",
            "llama-3.3-70b-versatile",
            "allam-2-7b"
        ]

        api_key = (custom_key or self.config.get("GROQ", "api_key", fallback="")).strip()
        if not api_key:
            return fallback_groq

        url = "https://api.groq.com/openai/v1/models"
        headers = {"Authorization": f"Bearer {api_key}"}

        try:
            res = requests.get(url, headers=headers, timeout=10)
            res.raise_for_status()
            models_raw = [m["id"] for m in res.json().get("data", [])]

            filtered = [
                m for m in models_raw
                if not any(ex in m.lower() for ex in ["whisper", "prompt-guard", "guard", "orpheus"])
            ]

            priority = [
                "qwen/qwen3.8-27b",
                "openai/gpt-oss-120b",
                "openai/gpt-oss-20b",
                "llama-3.3-70b-versatile",
                "allam-2-7b"
            ]

            sorted_models = []
            for p in priority:
                if p in filtered and p not in sorted_models:
                    sorted_models.append(p)
            for m in filtered:
                if m not in sorted_models:
                    sorted_models.append(m)

            return sorted_models or fallback_groq
        except Exception as e:
            print(f"[AIService] Error obteniendo modelos de Groq: {_redact(e)}")
            return fallback_groq

    def get_openai_models(self, custom_key: Optional[str] = None) -> List[str]:
        """Obtiene la lista de modelos activos en OpenAI."""
        fallback_openai = [
            "gpt-4o-mini",
            "gpt-4o",
            "o3-mini",
            "gpt-5.6-luna",
            "gpt-5.6-terra",
            "gpt-4-turbo"
        ]

        api_key = (custom_key or self.config.get("OPENAI", "api_key", fallback="")).strip()
        if not api_key:
            return fallback_openai

        url = "https://api.openai.com/v1/models"
        headers = {"Authorization": f"Bearer {api_key}"}

        try:
            res = requests.get(url, headers=headers, timeout=10)
            res.raise_for_status()
            models_raw = [m["id"] for m in res.json().get("data", [])]

            filtered = [
                m for m in models_raw
                if any(k in m.lower() for k in ["gpt", "o1", "o3"])
                and not any(ex in m.lower() for ex in ["audio", "realtime", "whisper", "dall-e", "tts", "embedding"])
            ]

            priority = [
                "gpt-4o-mini",
                "gpt-4o",
                "o3-mini",
                "gpt-5.6-luna",
                "gpt-5.6-terra",
                "gpt-4-turbo"
            ]

            sorted_models = []
            for p in priority:
                if p in filtered and p not in sorted_models:
                    sorted_models.append(p)
            for m in sorted(filtered):
                if m not in sorted_models:
                    sorted_models.append(m)

            return sorted_models or fallback_openai
        except Exception as e:
            print(f"[AIService] Error obteniendo modelos de OpenAI: {_redact(e)}")
            return fallback_openai

    def _anthropic_key(self, custom_key: Optional[str] = None) -> str:
        """Clave de Anthropic: la pasada, la de config.ini ([ANTHROPIC] api_key) o la variable ANTHROPIC_API_KEY."""
        return (custom_key or self.config.get("ANTHROPIC", "api_key", fallback="")
                or os.environ.get("ANTHROPIC_API_KEY", "")).strip()

    @staticmethod
    def _anthropic_headers(key: str) -> Dict[str, str]:
        return {"x-api-key": key, "anthropic-version": ANTHROPIC_VERSION, "content-type": "application/json"}

    def get_anthropic_models(self, custom_key: Optional[str] = None) -> List[str]:
        """Obtiene la lista de modelos Claude disponibles para la clave (o la lista conocida si no hay clave)."""
        key = self._anthropic_key(custom_key)
        if not key:
            return list(ANTHROPIC_FALLBACK_MODELS)
        try:
            res = requests.get(f"{ANTHROPIC_API}/models", headers=self._anthropic_headers(key),
                               params={"limit": 100}, timeout=10)
            res.raise_for_status()
            ids = [m["id"] for m in res.json().get("data", []) if m.get("id", "").startswith("claude")]
            ordered = ([m for m in ANTHROPIC_FALLBACK_MODELS if m in ids]
                       + [m for m in ids if m not in ANTHROPIC_FALLBACK_MODELS])
            return ordered or list(ANTHROPIC_FALLBACK_MODELS)
        except Exception as e:
            print(f"[AIService] Error obteniendo modelos de Anthropic: {_redact(e)}")
            return list(ANTHROPIC_FALLBACK_MODELS)

    # ─── PETICIONES DIRECTAS POR PROVEEDOR ─────────────────────────────────────

    def get_gemini_response(self, prompt: str, model_name: Optional[str] = None, api_key: Optional[str] = None) -> str:
        """Ejecuta una petición de generación con Google Gemini."""
        if not model_name:
            model_name = self.config.get("GEMINI", "model", fallback="") or "gemini-2.5-flash"

        if not self._ensure_gemini(api_key):
            return "Error: No se ha configurado la API Key de Google Gemini."

        t0 = time.monotonic()
        try:
            import google.generativeai as genai
            model = genai.GenerativeModel(model_name)
            response = model.generate_content(prompt)
            usage.record("gemini", model_name, *usage.tokens_from_gemini(response), time.monotonic() - t0)
            return response.text or ""
        except Exception as e:
            usage.record("gemini", model_name, seconds=time.monotonic() - t0, ok=False)
            return self._format_error("Gemini", e, model_name)

    def get_groq_response(self, prompt: str, model: Optional[str] = None, api_key: Optional[str] = None,
                          timeout: int = 30) -> str:
        """Ejecuta una petición de generación con Groq Cloud."""
        if not model:
            model = self.config.get("GROQ", "model", fallback="") or "qwen/qwen3.8-27b"

        key = (api_key or self.config.get("GROQ", "api_key", fallback="")).strip()
        if not key:
            return "Error: No se ha configurado la API Key de Groq."

        url = "https://api.groq.com/openai/v1/chat/completions"
        headers = {
            "Authorization": f"Bearer {key}",
            "Content-Type": "application/json"
        }
        data = {
            "model": model,
            "messages": [{"role": "user", "content": prompt}],
            "temperature": 0.7
        }

        t0 = time.monotonic()
        try:
            res = requests.post(url, headers=headers, json=data, timeout=timeout)
            res.raise_for_status()
            parsed = res.json()
            usage.record("groq", model, *usage.tokens_from_response(parsed), time.monotonic() - t0)
            return parsed["choices"][0]["message"]["content"] or ""
        except Exception as e:
            usage.record("groq", model, seconds=time.monotonic() - t0, ok=False)
            return self._format_error("Groq", e, model)

    def get_openai_response(self, prompt: str, model: Optional[str] = None, api_key: Optional[str] = None,
                            timeout: int = 30) -> str:
        """Ejecuta una petición de generación con OpenAI."""
        if not model:
            model = self.config.get("OPENAI", "model", fallback="") or "gpt-4o-mini"

        key = (api_key or self.config.get("OPENAI", "api_key", fallback="")).strip()
        if not key:
            return "Error: No se ha configurado la API Key de OpenAI."

        url = "https://api.openai.com/v1/chat/completions"
        headers = {
            "Authorization": f"Bearer {key}",
            "Content-Type": "application/json"
        }
        data = {
            "model": model,
            "messages": [{"role": "user", "content": prompt}],
            "temperature": 0.7
        }

        t0 = time.monotonic()
        try:
            res = requests.post(url, headers=headers, json=data, timeout=timeout)
            res.raise_for_status()
            parsed = res.json()
            usage.record("openai", model, *usage.tokens_from_response(parsed), time.monotonic() - t0)
            return parsed["choices"][0]["message"]["content"] or ""
        except Exception as e:
            usage.record("openai", model, seconds=time.monotonic() - t0, ok=False)
            return self._format_error("OpenAI", e, model)

    def get_anthropic_response(self, prompt: str, model: Optional[str] = None, api_key: Optional[str] = None,
                               timeout: int = 60, max_tokens: int = 4096) -> str:
        """Ejecuta una petición de generación con Anthropic (Claude) por la API de Messages."""
        if not model:
            model = self.config.get("ANTHROPIC", "model", fallback="") or "claude-sonnet-5-5"

        key = self._anthropic_key(api_key)
        if not key:
            return "Error: No se ha configurado la API Key de Anthropic."

        data = {
            "model": model,
            "max_tokens": max_tokens,
            "messages": [{"role": "user", "content": prompt}],
        }

        t0 = time.monotonic()
        try:
            res = requests.post(f"{ANTHROPIC_API}/messages", headers=self._anthropic_headers(key), json=data,
                                timeout=timeout)
            if not res.ok:
                try:
                    detail = res.json().get("error", {}).get("message", "")
                except ValueError:
                    detail = ""
                raise RuntimeError(f"{res.status_code} {detail or res.reason}")
            parsed = res.json()
            usage.record("anthropic", model, *usage.tokens_from_response(parsed), time.monotonic() - t0)
            blocks = parsed.get("content", [])
            return "".join(b.get("text", "") for b in blocks if b.get("type") == "text")
        except Exception as e:
            usage.record("anthropic", model, seconds=time.monotonic() - t0, ok=False)
            return self._format_error("Anthropic", e, model)

    # ─── VISIÓN (leer imágenes) ────────────────────────────────────────────────

    def _vision_model(self, provider: str) -> str:
        """Modelo con visión del proveedor: el configurado si sabemos que ve imágenes; si no, uno por defecto."""
        configured = (self.config.get("IA", "model", fallback="") if self._active_provider() == provider else "")
        configured = configured or self.config.get(provider.upper(), "model", fallback="")
        low = configured.lower()
        if provider == "gemini":
            return configured if "gemini" in low else "gemini-2.5-flash"
        if provider == "anthropic":
            return configured if "claude" in low else "claude-sonnet-5-5"
        if provider == "openai":
            return configured if any(k in low for k in VISION_OPENAI_HINTS) else "gpt-4o-mini"
        return configured if any(k in low for k in VISION_GROQ_HINTS) else GROQ_VISION_MODEL

    def _active_provider(self) -> str:
        p = self.config.get("IA", "provider", fallback="Gemini").strip().lower()
        return "anthropic" if ("anthropic" in p or "claude" in p) else "groq" if "groq" in p else "openai" if "openai" in p else "gemini"

    def _has_key(self, provider: str) -> bool:
        if provider == "gemini":
            return bool(self.config.get("GEMINI", "api_key", fallback="").strip())
        if provider == "anthropic":
            return bool(self._anthropic_key())
        return bool(self.config.get(provider.upper(), "api_key", fallback="").strip())

    def vision_providers(self) -> List[str]:
        """Proveedores con clave que pueden leer imágenes, el activo primero. Los que no tienen clave se saltan."""
        order = [self._active_provider()] + [p for p in VISION_ORDER if p != self._active_provider()]
        return [p for p in order if self._has_key(p)]

    def has_vision_key(self) -> bool:
        return bool(self.vision_providers())

    def _vision_request(self, provider: str, prompt: str, data: bytes, mime: str, timeout: int) -> str:
        import base64
        model = self._vision_model(provider)
        b64 = base64.b64encode(data).decode("ascii")
        t0 = time.monotonic()
        try:
            if provider == "gemini":
                if not self._ensure_gemini():
                    return "Error: No se ha configurado la API Key de Google Gemini."
                import google.generativeai as genai
                resp = genai.GenerativeModel(model).generate_content(
                    [prompt, {"mime_type": mime, "data": data}], request_options={"timeout": timeout})
                usage.record(provider, model, *usage.tokens_from_gemini(resp), time.monotonic() - t0)
                return resp.text or ""
            if provider == "anthropic":
                body = {"model": model, "max_tokens": 1024, "messages": [{"role": "user", "content": [
                    {"type": "image", "source": {"type": "base64", "media_type": mime, "data": b64}},
                    {"type": "text", "text": prompt}]}]}
                res = requests.post(f"{ANTHROPIC_API}/messages", headers=self._anthropic_headers(self._anthropic_key()),
                                    json=body, timeout=timeout)
                if not res.ok:
                    raise RuntimeError(f"{res.status_code} {res.reason}")
                parsed = res.json()
                usage.record(provider, model, *usage.tokens_from_response(parsed), time.monotonic() - t0)
                return "".join(b.get("text", "") for b in parsed.get("content", []) if b.get("type") == "text")
            # OpenAI y Groq comparten el formato de chat con image_url
            url = ("https://api.openai.com/v1/chat/completions" if provider == "openai"
                   else "https://api.groq.com/openai/v1/chat/completions")
            key = self.config.get(provider.upper(), "api_key", fallback="").strip()
            body = {"model": model, "temperature": 0.2, "messages": [{"role": "user", "content": [
                {"type": "text", "text": prompt},
                {"type": "image_url", "image_url": {"url": f"data:{mime};base64,{b64}"}}]}]}
            res = requests.post(url, headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"},
                                json=body, timeout=timeout)
            res.raise_for_status()
            parsed = res.json()
            usage.record(provider, model, *usage.tokens_from_response(parsed), time.monotonic() - t0)
            return parsed["choices"][0]["message"]["content"] or ""
        except Exception as e:
            usage.record(provider, model, seconds=time.monotonic() - t0, ok=False)
            return self._format_error(provider.capitalize(), e, model)

    def generate_vision_completion(self, prompt: str, image_bytes: bytes, mime: str = "image/jpeg",
                                   timeout: int = 60) -> str:
        """Pregunta sobre una imagen. Prueba el proveedor activo y, si falla, los demás con clave y visión
        (saltando los que no tienen clave). Devuelve el texto o un mensaje de error (is_error_response)."""
        if not self.is_enabled():
            return "La Inteligencia Artificial se encuentra desactivada en los ajustes."
        providers = self.vision_providers()
        if not providers:
            return "Error: Configura una API key de Gemini, OpenAI, Anthropic o Groq para leer imágenes."
        last = ""
        for p in providers:
            out = self._vision_request(p, prompt, image_bytes, mime, timeout)
            if out and not self.is_error_response(out):
                return out
            last = out or last
        return last or "Error: Ningún proveedor de IA pudo leer la imagen."

    # ─── VERIFICACIÓN Y PRUEBAS DE CONEXIÓN (API HEALTH CHECK) ────────────────

    def test_connection(
        self,
        provider: str,
        api_key: Optional[str] = None,
        model_name: Optional[str] = None
    ) -> Dict[str, Any]:
        """
        Prueba la conectividad y validez de la API Key enviando una solicitud ligera.
        Retorna un diccionario estructurado con el estado, latencia y mensaje descriptivo.
        """
        provider_norm = (provider or "gemini").strip().lower()
        test_prompt = "Hola, responde únicamente con la palabra OK."
        start_time = time.time()

        if "gemini" in provider_norm:
            target_model = model_name or self.config.get("GEMINI", "model", fallback="gemini-2.5-flash")
            response = self.get_gemini_response(test_prompt, model_name=target_model, api_key=api_key)
            provider_title = "Google Gemini"
        elif "groq" in provider_norm:
            target_model = model_name or self.config.get("GROQ", "model", fallback="qwen/qwen3.8-27b")
            response = self.get_groq_response(test_prompt, model=target_model, api_key=api_key)
            provider_title = "Groq Cloud"
        elif "openai" in provider_norm:
            target_model = model_name or self.config.get("OPENAI", "model", fallback="gpt-4o-mini")
            response = self.get_openai_response(test_prompt, model=target_model, api_key=api_key)
            provider_title = "OpenAI"
        elif "anthropic" in provider_norm or "claude" in provider_norm:
            target_model = model_name or self.config.get("ANTHROPIC", "model", fallback="claude-sonnet-5-5")
            response = self.get_anthropic_response(test_prompt, model=target_model, api_key=api_key)
            provider_title = "Anthropic (Claude)"
        else:
            return {
                "success": False,
                "provider": provider,
                "model": model_name or "",
                "latency_ms": 0,
                "response": "",
                "error": f"Proveedor '{provider}' no soportado."
            }

        elapsed_ms = int((time.time() - start_time) * 1000)
        is_error = self.is_error_response(response)

        if is_error:
            return {
                "success": False,
                "provider": provider_title,
                "model": target_model,
                "latency_ms": elapsed_ms,
                "response": "",
                "error": response
            }
        else:
            clean_resp = (response or "").strip()
            return {
                "success": True,
                "provider": provider_title,
                "model": target_model,
                "latency_ms": elapsed_ms,
                "response": clean_resp,
                "error": ""
            }

    @staticmethod
    def is_error_response(text: str) -> bool:
        """Determina si la cadena de texto retornada representa un mensaje de error."""
        if not text or not isinstance(text, str):
            return True
        t = text.strip()
        if not t:
            return True
        if t.lower().startswith("error"):
            return True
        # Solo al principio: una respuesta válida de la IA puede llevar ⚠️ o ❌ en medio del texto
        return t.startswith(("⚠️", "❌", "⏳", "Cuota excedida", "Error de autenticación", "Error conectando"))

    # ─── COMPLETION INTELIGENTE CON FALLBACK ─────────────────────────────────

    def generate_ai_completion(
        self,
        prompt: str,
        model_name: Optional[str] = None,
        provider: Optional[str] = None
    ) -> str:
        """
        Genera una respuesta utilizando el proveedor y modelo configurados,
        con conmutación secuencial y fallback automático idéntico a MAGNETO.
        """
        if not self.is_enabled():
            return "La Inteligencia Artificial se encuentra desactivada en los ajustes."

        active_provider = (provider or self.config.get("IA", "provider", fallback="Gemini")).strip().lower()
        active_model = model_name or self.config.get("IA", "model", fallback="")

        # 0. Si el proveedor activo es Anthropic (Claude)
        if "anthropic" in active_provider or "claude" in active_provider:
            res = self.get_anthropic_response(prompt, model=active_model)
            if res and not self.is_error_response(res):
                return res
            if self._ensure_gemini():
                res_gemini = self.get_gemini_response(prompt, model_name="gemini-2.5-flash")
                if res_gemini and not self.is_error_response(res_gemini):
                    return res_gemini
            res_openai = self.get_openai_response(prompt)
            if res_openai and not self.is_error_response(res_openai):
                return res_openai
            return res or "Error: Ningún proveedor de IA disponible."

        # 1. Si el proveedor activo es Groq
        if "groq" in active_provider:
            res = self.get_groq_response(prompt, model=active_model)
            if res and not self.is_error_response(res):
                return res
            # Fallback a Gemini
            if self._ensure_gemini():
                res_gemini = self.get_gemini_response(prompt, model_name="gemini-2.5-flash")
                if res_gemini and not self.is_error_response(res_gemini):
                    return res_gemini
            # Fallback a OpenAI
            res_openai = self.get_openai_response(prompt)
            if res_openai and not self.is_error_response(res_openai):
                return res_openai
            return res or "Error: Ningún proveedor de IA disponible."

        # 2. Si el proveedor activo es OpenAI
        if "openai" in active_provider:
            res = self.get_openai_response(prompt, model=active_model)
            if res and not self.is_error_response(res):
                return res
            # Fallback a Gemini
            if self._ensure_gemini():
                res_gemini = self.get_gemini_response(prompt, model_name="gemini-2.5-flash")
                if res_gemini and not self.is_error_response(res_gemini):
                    return res_gemini
            # Fallback a Groq
            res_groq = self.get_groq_response(prompt)
            if res_groq and not self.is_error_response(res_groq):
                return res_groq
            return res or "Error: Ningún proveedor de IA disponible."

        # 3. Proveedor por defecto: Gemini
        res = self.get_gemini_response(prompt, model_name=active_model or "gemini-2.5-flash")
        if res and not self.is_error_response(res):
            return res

        # Fallback a Groq
        res_groq = self.get_groq_response(prompt)
        if res_groq and not self.is_error_response(res_groq):
            return res_groq

        # Fallback a OpenAI
        res_openai = self.get_openai_response(prompt)
        if res_openai and not self.is_error_response(res_openai):
            return res_openai

        return res or "Error: Ningún proveedor de IA disponible."
