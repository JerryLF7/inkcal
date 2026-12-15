#!/usr/bin/env python3
"""回归：GEMINI_FALLBACK_MODEL 备用模型。

主模型 429/5xx 时 analyzer 自动切备用模型；备用模型默认复用主模型的
key 与 base_url，也可用 GEMINI_FALLBACK_API_KEY / GEMINI_FALLBACK_BASE_URL
单独指定。不碰生产 .env（DOTENV_PATH 指向临时目录），不联网。
"""
import base64
import io
import os
import sys
import tempfile
from pathlib import Path
from types import SimpleNamespace

from PIL import Image

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT))

from src import env_file  # noqa: E402
from src import calorie_analyzer as ca  # noqa: E402

CHECKS = 0
ENV_KEYS = (
    "GEMINI_FALLBACK_MODEL",
    "GEMINI_FALLBACK_API_KEY",
    "GEMINI_FALLBACK_BASE_URL",
    "GEMINI_REASONING_EFFORT",
)


def check(desc, cond):
    global CHECKS
    CHECKS += 1
    if not cond:
        print(f"  FAIL: {desc}")
        raise AssertionError(desc)
    print(f"  OK: {desc}")


class FakeCompletions:
    def __init__(self, outcomes):
        self.outcomes = list(outcomes)
        self.calls = []

    def create(self, **kwargs):
        self.calls.append(kwargs)
        item = self.outcomes.pop(0)
        if isinstance(item, Exception):
            raise item
        return item


class FakeChat:
    def __init__(self, outcomes):
        self.completions = FakeCompletions(outcomes)


class FakeClient:
    def __init__(self, outcomes):
        self.chat = FakeChat(outcomes)


def ok_response(meal="测试餐", calories=500):
    payload = (
        '{"meal": "%s", "meal_detail": "", "calories": %s, '
        '"protein_g": 1, "carbs_g": 1, "fat_g": 1, "confidence": "high"}'
        % (meal, calories)
    )
    return SimpleNamespace(
        choices=[SimpleNamespace(message=SimpleNamespace(content=payload))]
    )


def err429():
    return Exception("Error code: 429 - Current group upstream load is saturated")


def make_analyzer(primary_outcomes, fallback_outcomes=None):
    analyzer = ca.CalorieAnalyzer(
        "primary-key",
        base_url="https://primary.example/v1",
        model="primary-model",
    )
    analyzer._client = FakeClient(primary_outcomes)
    if fallback_outcomes is not None:
        analyzer._fallback_client = FakeClient(fallback_outcomes)
    return analyzer


def noisy_jpeg(size=300):
    """生成一张不可压缩的 JPEG，用来测「大图才压缩」。"""
    pixels = bytes((i * 37 + i // 251) % 256 for i in range(size * size * 3))
    image = Image.frombytes("RGB", (size, size), pixels)
    buf = io.BytesIO()
    image.save(buf, format="JPEG", quality=95)
    return buf.getvalue()


def main():
    tmp_dir = Path(tempfile.mkdtemp())
    env_path = tmp_dir / ".env"
    original_path = env_file.DOTENV_PATH
    saved_env = {k: os.environ.pop(k, None) for k in ENV_KEYS}
    original_sleep = ca.time.sleep
    env_file.DOTENV_PATH = env_path
    ca.time.sleep = lambda _s: None
    try:
        print("── 1. 未配置时保持旧行为 ──")
        env_path.write_text("", encoding="utf-8")
        check("get_fallback_model() 为空", ca.get_fallback_model() == "")
        analyzer = ca.CalorieAnalyzer(
            "primary-key", base_url="https://primary.example/v1",
            model="primary-model",
        )
        check("未配置 → 不创建备用 client", analyzer._fallback_client is None)

        analyzer = make_analyzer([err429()] * 6)
        check("无备用模型时 429 重试 6 次后返回空结果",
              analyzer.analyze(b"img") == {}
              and len(analyzer._client.chat.completions.calls) == 6)

        print("── 2. 从 .env 读取备用模型 ──")
        env_path.write_text("GEMINI_FALLBACK_MODEL=gpt-6.2-sol\n", encoding="utf-8")
        check("读到 gpt-6.2-sol", ca.get_fallback_model() == "gpt-6.2-sol")
        analyzer = ca.CalorieAnalyzer(
            "primary-key", base_url="https://primary.example/v1",
            model="primary-model",
        )
        check("构造时启用备用 client", analyzer._fallback_client is not None)
        check("备用模型名正确", analyzer.fallback_model == "gpt-6.2-sol")

        print("── 3. 主模型成功时不碰备用模型 ──")
        analyzer = make_analyzer([ok_response("主模型", 100)],
                                 [ok_response("备用模型", 999)])
        result = analyzer.analyze(b"img")
        check("返回主模型结果", result.get("calories") == 100)
        check("备用模型未被调用",
              len(analyzer._fallback_client.chat.completions.calls) == 0)

        print("── 4. 主模型 429 后切备用模型 ──")
        analyzer = make_analyzer([err429(), err429()],
                                 [ok_response("备用模型", 700)])
        result = analyzer.analyze(b"img")
        check("返回备用模型结果", result.get("calories") == 700)
        check("主模型只试 2 次就切走",
              len(analyzer._client.chat.completions.calls) == 2)
        fb_calls = analyzer._fallback_client.chat.completions.calls
        check("备用模型被调用一次", len(fb_calls) == 1)
        check("调用的是备用模型名", fb_calls[0]["model"] == "gpt-6.2-sol")

        print("── 5. 备用模型默认复用主模型的 key/base_url ──")
        analyzer = ca.CalorieAnalyzer(
            "primary-key", base_url="https://primary.example/v1",
            model="primary-model",
        )
        check("key 复用主模型", analyzer._fallback_client.api_key == "primary-key")
        check("base_url 复用主模型",
              "primary.example" in str(analyzer._fallback_client.base_url))

        print("── 6. 可显式覆盖 key/base_url ──")
        env_path.write_text(
            "GEMINI_FALLBACK_MODEL=gpt-6.2-sol\n"
            "GEMINI_FALLBACK_API_KEY=fb-key\n"
            "GEMINI_FALLBACK_BASE_URL=https://fb.example/v1\n",
            encoding="utf-8",
        )
        analyzer = ca.CalorieAnalyzer(
            "primary-key", base_url="https://primary.example/v1",
            model="primary-model",
        )
        check("key 用显式值", analyzer._fallback_client.api_key == "fb-key")
        check("base_url 用显式值",
              "fb.example" in str(analyzer._fallback_client.base_url))

        print("── 7. 文本补录与重分析同样走备用模型 ──")
        analyzer = make_analyzer([err429(), err429()],
                                 [ok_response("文本餐", 320)])
        result = analyzer.analyze_text("一碗牛肉面")
        check("analyze_text 返回备用模型结果", result.get("calories") == 320)
        check("analyze_text 调用了备用模型",
              analyzer._fallback_client.chat.completions.calls[0]["model"]
              == "gpt-6.2-sol")

        analyzer = make_analyzer([err429(), err429()],
                                 [ok_response("重分析餐", 880)])
        result = analyzer.reanalyze(
            b"img",
            {"meal": "旧", "meal_detail": "", "calories": 1,
             "protein_g": 0, "carbs_g": 0, "fat_g": 0, "confidence": "low"},
            "其实还有一碗饭",
        )
        check("reanalyze 返回备用模型结果", result.get("calories") == 880)
        check("reanalyze 调用了备用模型",
              analyzer._fallback_client.chat.completions.calls[0]["model"]
              == "gpt-6.2-sol")

        print("── 8. 同名模型不重复建 client ──")
        env_path.write_text("GEMINI_FALLBACK_MODEL=primary-model\n", encoding="utf-8")
        analyzer = ca.CalorieAnalyzer(
            "primary-key", base_url="https://primary.example/v1",
            model="primary-model",
        )
        check("备用模型与主模型同名 → 不启用", analyzer._fallback_client is None)

        print("── 9. 大图只在切备用模型时压缩 ──")
        big_url = ("data:image/jpeg;base64,"
                   + base64.b64encode(noisy_jpeg()).decode("ascii"))
        old_bytes = ca.FALLBACK_IMAGE_MAX_BYTES
        old_edge = ca.FALLBACK_IMAGE_MAX_EDGE
        ca.FALLBACK_IMAGE_MAX_BYTES = 1000
        ca.FALLBACK_IMAGE_MAX_EDGE = 96
        try:
            analyzer = make_analyzer([err429(), err429()],
                                     [ok_response("备用", 1)])
            messages = [{"role": "user", "content": [
                {"type": "text", "text": "x"},
                {"type": "image_url", "image_url": {"url": big_url}},
            ]}]
            analyzer._complete(messages, label="test")
            primary_url = (analyzer._client.chat.completions.calls[0]["messages"][0]
                           ["content"][1]["image_url"]["url"])
            fallback_url = (analyzer._fallback_client.chat.completions.calls[0]
                            ["messages"][0]["content"][1]["image_url"]["url"])
            check("主模型仍收到原图", primary_url == big_url)
            check("备用模型收到压缩图",
                  fallback_url.startswith("data:image/jpeg;base64,")
                  and len(fallback_url) < len(big_url))
            check("压缩后的图仍是合法 JPEG",
                  base64.b64decode(fallback_url.split(",", 1)[1])[:3]
                  == b"\xff\xd8\xff")
            check("小图不压缩",
                  ca._shrink_image_data_url("data:image/jpeg;base64,AAAA")
                  == "data:image/jpeg;base64,AAAA")
        finally:
            ca.FALLBACK_IMAGE_MAX_BYTES = old_bytes
            ca.FALLBACK_IMAGE_MAX_EDGE = old_edge

        print("── 10. 多图路径必须构造合法 data URL ──")
        tools_src = (REPO_ROOT / "src" / "agent_tools.py").read_text(encoding="utf-8")
        check("agent_tools 的 data URL 带 data: 前缀（缺了模型会收不到图）",
              'data:{mime};base64,' in tools_src)

        print("── 11. 思考块 / code fence / 前后废话都要能解析 ──")
        def parse(content):
            resp = SimpleNamespace(choices=[SimpleNamespace(
                message=SimpleNamespace(content=content))])
            return ca.CalorieAnalyzer("k")._parse_response(resp)

        check("裸 JSON", parse('{"meal": "a"}') == {"meal": "a"})
        check("<think> 前置块被剥掉（2026-11-21 午餐事故）",
              parse('<think>**Estimating**\n\n</think>\n\n{"meal": "b"}')
              == {"meal": "b"})
        check("思考块里带 JSON 不会误取",
              parse('<analysis>{"fake": 1}</analysis>{"meal": "c"}')
              == {"meal": "c"})
        check("code fence 包裹", parse('```json\n{"meal": "d"}\n```') == {"meal": "d"})
        check("思考块 + code fence 混排",
              parse('<think>x</think>\n```json\n{"meal": "e"}\n```')
              == {"meal": "e"})
        check("JSON 后面跟解释文字也能解析（取第一个完整对象）",
              parse('{"meal": "f"}\n希望有帮助') == {"meal": "f"})
        check("思考块与正文字段名冲突时以正文为准",
              parse('<think>meal=wrong</think>{"meal": "right"}')["meal"] == "right")

        print("── 12. 分析失败不能伪装成「非食物」 ──")
        from src import agent_tools
        from src import agent_harness
        import inspect

        src_tools = inspect.getsource(agent_tools.analyze_with_gemini)
        check("工具在无可用估算时返回 ok=false",
              "is_failed_result(result)" in src_tools and '"ok": False' in src_tools)
        src_harness = inspect.getsource(agent_harness.AgentHarness)
        check("harness 丢弃「失败导致的 skip」决策",
              "_drop_failed_analysis_decisions" in src_harness)

        from src.agent_contract import Decision
        harness = agent_harness.AgentHarness(
            luna_api_key="dummy", luna_model="dummy")
        harness._analysis_failed = {"fail1"}
        keep = Decision(
            asset_ids=["okphoto"], action="skip", relation="rejected",
            target_asset_id=None, result={"meal": "not real food"},
            reasoning="真非食物", prompt_for_gemini=None,
        )
        drop = Decision(
            asset_ids=["fail1"], action="skip", relation="rejected",
            target_asset_id=None, result={"meal": ""},
            reasoning="模型失败", prompt_for_gemini=None,
        )
        add = Decision(
            asset_ids=["fail1"], action="add", relation="new_meal",
            target_asset_id=None,
            result={"meal": "盒饭", "calories": 800, "protein_g": 30,
                    "carbs_g": 90, "fat_g": 35, "confidence": "medium"},
            reasoning="成功估算", prompt_for_gemini=None,
        )
        out = harness._drop_failed_analysis_decisions([keep, drop, add])
        check("真非食物的 skip 保留", keep in out)
        check("失败导致的 skip 被丢弃（照片保持 pending）", drop not in out)
        check("同一照片的成功 add 不被误伤", add in out)
        check("没有失败记录时一律不动",
              harness._drop_failed_analysis_decisions([keep, add]) == [keep, add])
        src_main = (REPO_ROOT / "main.py").read_text(encoding="utf-8")
        check("legacy 路径不再把 analysis_failed 写进 classified_non_food",
              'if err == "not_food":' in src_main
              and "analysis_failed\", aid, None)" in src_main)

        print("── 13. 记录实际命中的模型（主模型 / fallback）──")
        env_path.write_text("GEMINI_FALLBACK_MODEL=gpt-6.2-sol\n", encoding="utf-8")
        analyzer = make_analyzer([ok_response("主模型", 100)],
                                 [ok_response("备用模型", 999)])
        analyzer.analyze(b"img")
        check("主模型成功 → last_model_used 为主模型",
              analyzer.last_model_used == "primary-model")

        analyzer = make_analyzer([err429(), err429()],
                                 [ok_response("备用模型", 700)])
        analyzer.analyze(b"img")
        check("切 fallback 成功 → last_model_used 为备用模型",
              analyzer.last_model_used == "gpt-6.2-sol")

        # 响应体自带 model 字段时以响应为准（网关可能回报真实模型名）
        resp = ok_response("网关模型", 120)
        resp.model = "gemini-4-hydrogen"
        analyzer = make_analyzer([resp])
        analyzer.analyze(b"img")
        check("响应体 model 字段优先于配置名",
              analyzer.last_model_used == "gemini-4-hydrogen")

        analyzer = make_analyzer([ok_response("先成功", 1)],
                                 [ok_response("备用", 2)])
        analyzer.analyze(b"img")
        analyzer._client = FakeClient([err429(), err429()])
        analyzer._fallback_client = FakeClient([err429()] * 6)
        analyzer._complete([{"role": "user", "content": "x"}], label="test")
        check("全部失败 → last_model_used 清空为 None",
              analyzer.last_model_used is None)

        analyzer = make_analyzer([err429(), err429()],
                                 [ok_response("备用模型", 700)])
        analyzer.analyze(b"img")
        analyzer.remember_model_for_assets(["a1", "a2"])
        check("按 asset_id 记住实际模型",
              analyzer.model_used_for("a1") == "gpt-6.2-sol"
              and analyzer.model_used_for("a2") == "gpt-6.2-sol")
        check("未记录 asset 时退回最近一次调用的模型",
              analyzer.model_used_for("other") == "gpt-6.2-sol")
        from src.pipeline_ops import _build_record
        rec = _build_record(
            "a1", "immich", "2026-12-15T12:00:00+08:00", "",
            {"meal": "盒饭", "calories": 800, "protein_g": 30,
             "carbs_g": 90, "fat_g": 35, "confidence": "medium"},
            model_used=f"agent+{analyzer.model_used_for('a1')}",
        )
        check("_build_record 把实际模型写入 model_used",
              rec.get("model_used") == "agent+gpt-6.2-sol")
        rec_legacy = _build_record(
            "a2", "immich", "2026-12-15T12:00:00+08:00", "",
            {"meal": "盒饭", "calories": 800}, model_used="gemini-4-hydrogen",
        )
        check("非 agent 路径原样记录模型名",
              rec_legacy.get("model_used") == "gemini-4-hydrogen")
    finally:
        env_file.DOTENV_PATH = original_path
        ca.time.sleep = original_sleep
        for k, v in saved_env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v

    print(f"\nALL {CHECKS} CHECKS PASSED.")


if __name__ == "__main__":
    main()
