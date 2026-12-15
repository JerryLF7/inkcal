"""
Calorie analysis via OpenAI-compatible API (Gemini / custom endpoint).
Only called for photos already identified as food by local detector.
"""

import base64
import json
import logging
import os
import re
import time
from typing import Any

from openai import APITimeoutError, OpenAI

from src.env_file import raw_env
from src.prompts.loader import get_analyze_prompt, get_reanalyze_prompt, get_analyze_text_prompt

logger = logging.getLogger(__name__)

MAX_RETRIES = 5
RETRY_BACKOFF = 2  # seconds, doubles each retry
# 单次请求超时。SDK 默认 600s，配合上面 6 次尝试，一张卡死的图能把 run 锁住一小时，
# 期间 cron 每 10 分钟的那次全部被单实例锁挡掉。正常一餐约 50s（high 档），180s 留了 3 倍余量。
REQUEST_TIMEOUT = 180

# ── 推理强度（thinking budget）────────────────────────────────────────
# 网关只认 OpenAI 的 `reasoning_effort`，其他形状——reasoning.effort、
# reasoning.max_tokens、thinking_level、thinking_config、thinking_budget、
# thinking.budget_tokens、thinkingConfig.thinkingBudget、
# generationConfig.thinkingConfig——**全部被静默丢弃**，而且未知字段名
# （甚至乱填的 key）都返回 200 不报错，`reasoning_effort` 传非法值同样不 400，
# 所以只能靠 usage.completion_tokens_details.reasoning_tokens 做行为判别。
# 探测日期 2026-10-15，模型 gemini-3.1-pro-preview。
#
# 可选档位（写在 .env 的 GEMINI_REASONING_EFFORT）：
#   none / minimal / low   思考归零。最快，但估算最不稳，不推荐用于入库。
#   medium                 等于网关不传参数时的默认档。
#   high                   默认值。比默认档多约 2.2 倍思考量。
#
# 真实餐照实测（四菜一饭盒饭，入库值 1040 kcal）：
#   默认/medium  17–28s，reasoning 780–810，confidence 多为 medium
#   high         30–36s，reasoning 1470–2240，confidence 出现过 high
# 三图同餐组 high 32s / reasoning 2781；纯文本补录 high 14.5s。
# 代价约每次调用 +10s，换的是估算稳定性——这是入库数值，值得。
DEFAULT_REASONING_EFFORT = "high"
VALID_REASONING_EFFORTS = ("none", "minimal", "low", "medium", "high")
_ENV_KEY = "GEMINI_REASONING_EFFORT"


def get_reasoning_effort() -> str:
    """当前推理强度。**每次调用都重新解析**，所以改完 .env 下一次分析就生效，不用重启。

    优先级：`.env` 文件 > 进程环境变量 > 默认值 `high`。文件优先是刻意的——用户改的是
    `.env`，而长驻进程（Flask）的 os.environ 是启动时的快照。

    档位名大小写不敏感。非法值一律回退默认值并告警：网关对无法识别的档位不报错、
    而是静默按高档跑，所以写错的代价是每次调用都白烧一倍以上的思考量，且没有任何
    报错——必须自己拦住。
    """
    raw = raw_env(_ENV_KEY)
    origin = ".env"
    if raw is None:
        raw = os.getenv(_ENV_KEY)
        origin = "环境变量"
    if raw is None or raw == "":
        return DEFAULT_REASONING_EFFORT

    value = raw.strip().lower()
    if value not in VALID_REASONING_EFFORTS:
        logger.warning(
            "GEMINI_REASONING_EFFORT=%r（来自 %s）不是合法档位，回退默认值 %s。可选：%s",
            raw, origin, DEFAULT_REASONING_EFFORT, " / ".join(VALID_REASONING_EFFORTS),
        )
        return DEFAULT_REASONING_EFFORT
    return value

# ── 备用模型（主模型 429/5xx 时兜底）────────────────────────────────
# 2026-11-20 事故：GEMINI_MODEL=gemini-4-argon 整天 429
#（"Current group upstream load is saturated"），cron 与手动选图全部失败；
# 失败结果又被 Luna 按契约写成 skip → 照片进 classified_non_food 永久忽略。
# 备用模型只用主模型的 key/base_url，除非显式覆盖。
_FALLBACK_MODEL_ENV = "GEMINI_FALLBACK_MODEL"
_FALLBACK_API_KEY_ENV = "GEMINI_FALLBACK_API_KEY"
_FALLBACK_BASE_URL_ENV = "GEMINI_FALLBACK_BASE_URL"

# 备用模型收到大图可能直接 400（"unsupported image"）或声称没看到照片
#（2026-11-20 实测 4MB 原图在 gpt-6.2-sol 上时好时坏，1600px 缩图稳定）。
# 只在切 fallback 时压缩，主模型仍看原图。
FALLBACK_IMAGE_MAX_BYTES = 1_500_000
FALLBACK_IMAGE_MAX_EDGE = 2048
FALLBACK_IMAGE_QUALITY = 85


def _shrink_image_data_url(url: str) -> str:
    """把过大的 data URL 压成 JPEG；任何异常都原样返回。"""
    if not isinstance(url, str) or not url.startswith("data:image/"):
        return url
    if ";base64," not in url:
        return url
    try:
        raw = base64.b64decode(url.split(",", 1)[1])
        if len(raw) <= FALLBACK_IMAGE_MAX_BYTES:
            return url
        import io

        from PIL import Image

        image = Image.open(io.BytesIO(raw))
        image.thumbnail((FALLBACK_IMAGE_MAX_EDGE, FALLBACK_IMAGE_MAX_EDGE))
        if image.mode not in ("RGB", "L"):
            image = image.convert("RGB")
        buf = io.BytesIO()
        image.save(buf, format="JPEG", quality=FALLBACK_IMAGE_QUALITY)
        shrunk = buf.getvalue()
        if len(shrunk) >= len(raw):
            return url
        return "data:image/jpeg;base64," + base64.b64encode(shrunk).decode("ascii")
    except Exception as e:
        logger.warning("备用模型图片压缩失败，按原图发送: %s", e)
        return url


def _shrink_messages(messages: list[dict]) -> list[dict]:
    """返回一份把大图压小的 messages 副本（只动 image_url）。"""
    out: list[dict] = []
    for message in messages:
        content = message.get("content")
        if not isinstance(content, list):
            out.append(message)
            continue
        new_content = []
        for item in content:
            if (isinstance(item, dict) and item.get("type") == "image_url"
                    and isinstance(item.get("image_url"), dict)):
                image_url = dict(item["image_url"])
                image_url["url"] = _shrink_image_data_url(image_url.get("url", ""))
                item = {**item, "image_url": image_url}
            new_content.append(item)
        out.append({**message, "content": new_content})
    return out


def _env_value(key: str) -> str | None:
    """`.env` 优先，其次进程环境变量（与 FOOD_THRESHOLD 同一套热更新语义）。"""
    raw = raw_env(key)
    if raw is None:
        raw = os.getenv(key)
    return raw


def get_fallback_model() -> str:
    """备用模型名；空/未设置 = 不启用 fallback。"""
    return (_env_value(_FALLBACK_MODEL_ENV) or "").strip()


# ── 模型输出的思考块 ─────────────────────────────────────────────────
# 2026-11-21：gpt-6.2-sol 即使带 response_format=json_object，仍会先吐
# `<think>**Estimating meal calories**</think>` 再给 JSON。旧解析器直接
# json.loads → 失败 → 返回 {} → Luna 按契约写 skip → 午餐照片进
# classified_non_food 永久忽略（cron 不再重试）。思考块不是分析结果，
# 解析前必须剥掉；同时容忍 JSON 前后的解释性文字与 code fence 混排。
_THINK_BLOCK_RE = re.compile(
    r"<(think|analysis|reasoning)\b[^>]*>.*?</\1\s*>",
    re.DOTALL | re.IGNORECASE,
)


def _strip_code_fences(text: str) -> str:
    if text.startswith("```json"):
        text = text[7:]
    elif text.startswith("```"):
        text = text[3:]
    if text.endswith("```"):
        text = text[:-3]
    return text.strip()


def _strip_reasoning_preamble(text: str) -> str:
    """剥掉 <think>…</think> 等思考块，并前进到第一个 `{`。"""
    if not text:
        return text
    cleaned = _THINK_BLOCK_RE.sub("", text).strip()
    if not cleaned.startswith("{"):
        start = cleaned.find("{")
        if start > 0:
            cleaned = cleaned[start:]
    return cleaned


def clean_model_json(text: str) -> str:
    """把模型原始输出清成「从 JSON 开始」的文本（幂等，多跑一轮兜住
    思考块与 code fence 的任意嵌套顺序）。"""
    text = (text or "").strip()
    for _ in range(2):
        before = text
        text = _strip_code_fences(text)
        text = _strip_reasoning_preamble(text)
        if text == before:
            break
    return text


# Prompts live in src/prompts/*.md — see src/prompts/loader.py.

# 失败与「不是食物」是两件不同的事，别混用：
#   _empty_result() → {}（失败，调用方必须中止，绝不写库）
#   meal="not real food" → 合法判定，跳过入库
def is_non_food(result: dict | None) -> bool:
    """Gemini 明确判定「这不是食物」——合法跳过，不是失败。"""
    return bool(result) and str(result.get("meal", "")).strip().lower() == "not real food"


def is_failed_result(result: dict | None) -> bool:
    """分析没产出可用估算（API 报错 / JSON 解析失败 / meal 缺失）。

    2026-11-01 事故：失败时 `_empty_result()` 曾返回一整套假数值
    （meal="unknown"、calories=0、confidence="low"），而调用方写的是
    `result.get("calories", primary["calories"])`——键存在，默认值永不生效，
    于是一次重分析失败就把已有记录刷成 0 kcal。现在失败返回 `{}`，
    并且统一用这个函数判断，别再看 meal == "unknown"。
    """
    if not result:
        return True
    return str(result.get("meal", "")).strip().lower() in ("", "unknown")


class CalorieAnalyzer:
    def __init__(self, api_key: str, base_url: str | None = None,
                 model: str = "gemini-3-flash-preview",
                 fallback_model: str | None = None,
                 fallback_api_key: str | None = None,
                 fallback_base_url: str | None = None):
        client_kwargs = {"api_key": api_key, "timeout": REQUEST_TIMEOUT}
        if base_url:
            client_kwargs["base_url"] = base_url
        self.model = model
        # 最近一次成功调用实际命中的模型名（主模型或备用模型）。
        # 供入库写入 records.model_used——默认配置名不算数，要看真正成功的那次。
        self.last_model_used: str | None = None
        # analyze_with_gemini 按 asset_id 记住各自那次调用实际命中的模型，
        # 供 agent 批量决策落库时逐条取用（一个 batch 可能多次调用）。
        self.model_by_asset: dict[str, str] = {}
        self._client = OpenAI(max_retries=0, **client_kwargs)

        resolved = fallback_model if fallback_model is not None else get_fallback_model()
        self.fallback_model = (resolved or "").strip()
        self._fallback_client = None
        if self.fallback_model and self.fallback_model != model:
            fb_key = fallback_api_key or _env_value(_FALLBACK_API_KEY_ENV) or api_key
            fb_base = fallback_base_url or _env_value(_FALLBACK_BASE_URL_ENV) or base_url
            fb_kwargs = {"api_key": fb_key, "timeout": REQUEST_TIMEOUT}
            if fb_base:
                fb_kwargs["base_url"] = fb_base
            self._fallback_client = OpenAI(max_retries=0, **fb_kwargs)

    def _complete(self, messages: list[dict], label: str = "Gemini", **kwargs):
        """一次 chat completion，主模型失败时切备用模型。

        有 fallback 时主模型只试 2 次（约 6s）就切走——上游整组饱和时把
        MAX_RETRIES 的 62s 全烧在一个已经挂掉的模型上没有任何意义；备用模型
        仍按 MAX_RETRIES 重试。无 fallback 时保持原来的重试次数与行为。
        """
        candidates = [(self._client, self.model, "主模型")]
        if self._fallback_client is not None:
            candidates.append((self._fallback_client, self.fallback_model, "fallback"))

        self.last_model_used = None
        last_error: Exception | None = None
        for idx, (client, model, name) in enumerate(candidates):
            attempts = MAX_RETRIES + 1
            if idx == 0 and len(candidates) > 1:
                attempts = min(attempts, 2)
            payload_messages = _shrink_messages(messages) if idx > 0 else messages
            for attempt in range(attempts):
                try:
                    r = client.chat.completions.create(
                        model=model,
                        messages=payload_messages,
                        temperature=0.2,
                        response_format={"type": "json_object"},
                        reasoning_effort=get_reasoning_effort(),
                        **kwargs,
                    )
                    # 以响应体回报的模型名为准（兼容网关改写模型名），
                    # 响应里没有则退回本次实际调用的候选模型名。
                    resp_model = getattr(r, "model", None)
                    if isinstance(resp_model, dict):
                        resp_model = resp_model.get("model")
                    self.last_model_used = (
                        resp_model.strip()
                        if isinstance(resp_model, str) and resp_model.strip()
                        else model
                    )
                    return r
                except Exception as e:
                    last_error = e
                    if self._should_retry(e, attempt) and attempt + 1 < attempts:
                        delay = RETRY_BACKOFF ** (attempt + 1)
                        logger.warning("%s（%s，attempt %d/%d），%ds 后重试: %s",
                                       label, name, attempt + 1, attempts, delay,
                                       str(e)[:120])
                        time.sleep(delay)
                        continue
                    if idx + 1 < len(candidates):
                        logger.warning("%s（%s）失败，切换备用模型 %s: %s",
                                       label, name, self.fallback_model,
                                       str(e)[:120])
                    break
        logger.error("%s failed: %s", label, last_error)
        return None

    def remember_model_for_assets(self, asset_ids: list[str]) -> None:
        """把最近一次成功调用命中的模型绑定到本次分析的 asset_id 上。"""
        if not self.last_model_used:
            return
        for aid in asset_ids:
            self.model_by_asset[aid] = self.last_model_used

    def model_used_for(self, asset_id: str | None = None) -> str | None:
        """取某张照片实际命中的模型；没有按 asset 记录时退回最近一次调用。"""
        if asset_id:
            model = self.model_by_asset.get(asset_id)
            if model:
                return model
        return self.last_model_used

    def analyze(self, image_bytes: bytes) -> dict[str, Any]:
        """
        Send food photo to LLM and get calorie analysis.
        Retries on 429/503 with exponential backoff, then falls back.
        """
        b64 = base64.b64encode(image_bytes).decode("utf-8")
        data_url = f"data:image/jpeg;base64,{b64}"

        r = self._complete(
            messages=[
                {"role": "user", "content": [
                    {"type": "text", "text": get_analyze_prompt()},
                    {"type": "image_url", "image_url": {"url": data_url}},
                ]},
            ],
            label="Calorie analysis",
        )
        if r is None:
            return self._empty_result()
        return self._parse_response(r)

    def _should_retry(self, e: Exception, attempt: int) -> bool:
        if attempt >= MAX_RETRIES:
            return False
        # SDK 超时抛 APITimeoutError，文案是 "Request timed out."——不是 "timeout"，
        # 只靠下面的字符串匹配会漏掉，一次卡死就等于静默丢结果（2026-10-27 实测）。
        if isinstance(e, APITimeoutError):
            return True
        msg = str(e).lower()
        return (
            "429" in msg or "503" in msg or "502" in msg or "504" in msg
            or "rate" in msg or "overloaded" in msg
            or "bad gateway" in msg or "gateway timeout" in msg
            or "connection error" in msg or "timeout" in msg or "timed out" in msg
        )

    def _parse_response(self, r: Any) -> dict[str, Any]:
        if isinstance(r, str):
            text = r
        elif hasattr(r, "choices") and r.choices:
            text = r.choices[0].message.content or "{}"
        elif isinstance(r, dict) and "choices" in r and r["choices"]:
            text = r["choices"][0]["message"]["content"] or "{}"
        else:
            text = str(r)

        text = (text or "").strip()
        if not text:
            logger.warning("API returned empty content, raw response: %s", repr(r)[:500])
            text = "{}"

        # 剥思考块 / code fence / 前置解释文字（见 clean_model_json）
        text = clean_model_json(text)

        try:
            result = json.loads(text)
        except json.JSONDecodeError as e:
            result = None
            # 末尾有解释文字时，取第一个完整 JSON 对象
            try:
                result, _end = json.JSONDecoder().raw_decode(text)
                logger.warning("Parsed JSON ignoring trailing text")
            except json.JSONDecodeError:
                result = None
            # Try to fix common truncation: missing closing brace
            if result is None and not text.endswith("}"):
                try:
                    result = json.loads(text + "}")
                    logger.warning("Fixed truncated JSON by appending '}'")
                except json.JSONDecodeError:
                    result = None
            if result is None and text.count("{") != text.count("}"):
                # Extra closing brace(s); trim from the end until balanced
                trimmed = text.rstrip("}")
                while trimmed and trimmed.count("{") < trimmed.count("}"):
                    trimmed = trimmed[:-1].rstrip("}")
                try:
                    result = json.loads(trimmed)
                    logger.warning("Fixed unbalanced JSON by trimming extra '}'")
                except json.JSONDecodeError:
                    result = None
            if result is None:
                logger.error("JSON parse failed: %s | text: %s", e, text[:200])
                result = self._empty_result()

        logger.info("Gemini analysis: %s", result)
        return result

    def reanalyze(self, image_bytes: bytes | list[bytes], current_result: dict[str, Any], notes: str) -> dict[str, Any]:
        """Re-analyze a food photo (or all photos of one meal group) with
        user-provided additional context.

        image_bytes: 单张图，或同餐组的全部照片（联合评估整餐，重复食物只算一次）。
        """
        if isinstance(image_bytes, bytes):
            image_bytes = [image_bytes]
        image_contents = []
        for ib in image_bytes:
            b64 = base64.b64encode(ib).decode("utf-8")
            url = "data" + ":image/jpeg;base64," + b64
            image_contents.append({
                "type": "image_url",
                "image_url": {"url": url},
            })

        prompt = get_reanalyze_prompt().format(
            meal=current_result.get("meal", "unknown"),
            meal_detail=current_result.get("meal_detail", ""),
            calories=current_result.get("calories", 0),
            protein_g=current_result.get("protein_g", 0),
            carbs_g=current_result.get("carbs_g", 0),
            fat_g=current_result.get("fat_g", 0),
            confidence=current_result.get("confidence", "low"),
            notes=notes,
        )

        r = self._complete(
            messages=[
                {"role": "user", "content":
                    [{"type": "text", "text": prompt}] + image_contents},
            ],
            label="Reanalysis",
        )
        if r is None:
            return self._empty_result()
        return self._parse_response(r)

    def analyze_text(self, description: str, user_calories: float | None = None) -> dict[str, Any]:
        """Estimate calories and macronutrients from a text description of food."""
        prompt = get_analyze_text_prompt().format(description=description)

        r = self._complete(
            messages=[{"role": "user", "content": prompt}],
            label="Text calorie analysis",
        )
        if r is None:
            return self._empty_result()
        res = self._parse_response(r)
        if user_calories is not None and user_calories > 0:
            res["calories"] = float(user_calories)
        return res

    def _empty_result(self) -> dict[str, Any]:
        """分析失败的哨兵值：**空字典**，不是一整套假数值。

        以前这里返回 meal="unknown" + 全 0 的完整字典，调用方写
        `result.get("x", 旧值)` 时默认值永远不生效，一次失败就把库里
        正常记录覆盖成 0 kcal（2026-11-01 夜宵记录事故）。返回 {} 之后
        `is_failed_result()` 为真、`.get()` 的默认值也真正生效。
        """
        return {}

    def close(self):
        pass


def model_used_for(analyzer, asset_id: str | None = None) -> str | None:
    """安全读取 analyzer 实际命中的模型（兼容测试桩 FakeAnalyzer/MagicMock）。"""
    fn = getattr(analyzer, "model_used_for", None)
    if callable(fn):
        try:
            model = fn(asset_id)
        except Exception:
            model = None
    else:
        model = getattr(analyzer, "last_model_used", None)
    if isinstance(model, str) and model.strip():
        return model.strip()
    return None
