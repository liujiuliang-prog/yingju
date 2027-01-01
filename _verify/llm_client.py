# -*- coding: utf-8 -*-
"""统一免费 LLM 客户端：gemini / zhipu / groq，统一 generate_json 契约。

供 gemini_worker.py 与后续脚本使用；密钥均从本机文件读取，不回显。
  - gemini: gemini-3.5-flash-lite（生成 JSON 强，但无 tool call，高峰 503）
  - zhipu : glm-4-flash（JSON 与 tool call 均实测可用，稳定低延迟）
  - groq  : openai/gpt-oss-120b（可选兜底）
"""
import json
import random
import re
import threading
import time
import urllib.error
import urllib.request
from gemini_client import GeminiClient, DailyQuotaExhausted

ZHIPU_KEYFILE = r"D:\用户\wo92\My  Documents\创业项目\AI\智谱token for sanren.txt"
# 多账号免费 key 文件（轮换用；同账号重复的不计）
ZHIPU_KEYFILES = [
    ZHIPU_KEYFILE,
    r"D:\用户\wo92\My  Documents\投创项目\AI\智谱token.txt",
]
GROQ_KEYFILE = r"D:\用户\wo92\My  Documents\投创项目\AI\Groq key.txt"


class RateLimited(RuntimeError):
    """单个 key 触发频率限制（429 非日限）；多 key 池据此立即切下一个。"""


def _extract_zhipu_keys(path):
    try:
        s = open(path, encoding="utf-8", errors="replace").read()
    except OSError:
        return []
    return re.findall(r"[0-9a-fA-F]{16,}\.[0-9A-Za-z_-]{8,}", s)


def load_zhipu_keys(files=None):
    """读取全部可用智谱 key（去重保序）；key 只在本进程内存使用，不落盘不回显。"""
    out = []
    for p in (files or ZHIPU_KEYFILES):
        for k in _extract_zhipu_keys(p):
            if k not in out:
                out.append(k)
    if not out:
        out = [load_zhipu_key()]
    return out


def load_zhipu_key(path=ZHIPU_KEYFILE):
    vals = [x.strip() for x in open(path, encoding="utf-8", errors="replace").read().splitlines()
            if x.strip() and not x.strip().startswith("#")]
    if len(vals) >= 2 and "." in vals[1]:
        return vals[1]
    if len(vals) >= 2:
        return vals[0] + "." + vals[1]
    if vals:
        return vals[0]
    raise RuntimeError("ZHIPU_KEY_NOT_FOUND")


def load_groq_key(path=GROQ_KEYFILE):
    m = re.search(r"gsk_[A-Za-z0-9]{20,}", open(path, encoding="utf-8", errors="replace").read())
    if not m:
        raise RuntimeError("GROQ_KEY_NOT_FOUND")
    return m.group(0)


class OpenAICompatibleClient:
    def __init__(self, backend, model, key, url, min_interval=0.2, timeout=90, fail_fast_429=False):
        self.backend = backend
        self.model = model
        self.key = key
        self.url = url
        self.min_interval = min_interval
        self.timeout = timeout
        self.fail_fast_429 = fail_fast_429
        self._last = 0.0
        self.stats = {"calls": 0, "ok": 0, "retry_429": 0, "retry_5xx": 0,
                      "prompt_tokens": 0, "candidates_tokens": 0}

    def _pace(self):
        if self.min_interval > 0:
            wait = self.min_interval * (1 + random.uniform(-0.15, 0.15))
            dt = time.time() - self._last
            if dt < wait:
                time.sleep(wait - dt)

    def _raw(self, body, retries=5):
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        for attempt in range(retries):
            self._pace()
            req = urllib.request.Request(self.url, data=data, method="POST", headers={
                "Authorization": "Bearer " + self.key,
                "Content-Type": "application/json",
            })
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                    d = json.loads(resp.read().decode("utf-8"))
                    self._last = time.time()
                    self.stats["calls"] += 1
                    self.stats["ok"] += 1
                    u = d.get("usage") or {}
                    self.stats["prompt_tokens"] += u.get("prompt_tokens") or 0
                    self.stats["candidates_tokens"] += u.get("completion_tokens") or 0
                    return d
            except urllib.error.HTTPError as e:
                raw = e.read().decode("utf-8", errors="replace")
                try:
                    d = json.loads(raw)
                except Exception:
                    d = {"raw": raw[:400]}
                msg = str((d.get("error") or {}).get("message") or raw[:250])
                if e.code == 429:
                    self.stats["retry_429"] += 1
                    if re.search(r"per day|daily|quota.*exhaust|insufficient", msg, re.I):
                        raise DailyQuotaExhausted(msg)
                    if self.fail_fast_429:
                        raise RateLimited(msg)
                    time.sleep(min(60, 8 * (2 ** attempt)) + random.uniform(0, 2))
                    continue
                if e.code in (500, 502, 503, 504):
                    self.stats["retry_5xx"] += 1
                    if attempt == retries - 1:
                        raise RuntimeError("LLM_HTTP_%d: %s" % (e.code, msg))
                    time.sleep(min(20, 2 * (attempt + 1)) + random.uniform(0, 1.5))
                    continue
                raise RuntimeError("LLM_HTTP_%d: %s" % (e.code, msg))
            except Exception as e:
                if attempt == retries - 1:
                    raise
                time.sleep(2 * (attempt + 1))
        raise RuntimeError("LLM_RETRY_EXHAUSTED")

    def generate_json(self, prompt, system=None, max_output_tokens=2048, retries=5):
        msgs = []
        if system:
            msgs.append({"role": "system", "content": system})
        msgs.append({"role": "user", "content": prompt})
        d = self._raw({
            "model": self.model,
            "messages": msgs,
            "response_format": {"type": "json_object"},
            "temperature": 0.1,
            "max_tokens": max_output_tokens,
        }, retries=retries)
        txt = ""
        try:
            txt = d["choices"][0]["message"]["content"] or ""
        except Exception:
            raise RuntimeError("LLM_EMPTY_CHOICE: " + str(d)[:300])
        txt = txt.strip()
        if txt.startswith("```"):
            txt = re.sub(r"^```(?:json)?\s*|\s*```$", "", txt, flags=re.S)
        try:
            obj = json.loads(txt)
        except json.JSONDecodeError:
            # 兼容模型输出多个 JSON 对象拼接 / 逐行 JSONL
            dec = json.JSONDecoder()
            parts = []
            pos = 0
            n = len(txt)
            while pos < n:
                while pos < n and txt[pos] in " \t\r\n,":
                    pos += 1
                if pos >= n:
                    break
                try:
                    v, pos = dec.raw_decode(txt, pos)
                except json.JSONDecodeError:
                    break
                parts.append(v)
            if not parts:
                raise
            arrays = []
            for v in parts:
                if isinstance(v, dict):
                    if isinstance(v.get("items"), list):
                        arrays.extend(v["items"])
                    else:
                        for vv in v.values():
                            if isinstance(vv, list):
                                arrays.extend(vv)
                elif isinstance(v, list):
                    arrays.extend(v)
            return arrays
        # json_object 模式要求顶层为对象：兼容 {"items":[...]} / 首个数组值
        if isinstance(obj, dict):
            if isinstance(obj.get("items"), list):
                return obj["items"]
            for v in obj.values():
                if isinstance(v, list):
                    return v
        return obj


class RotatingClient:
    """多免费 key 轮换池：线程安全；每次调用轮转发起，遇 429 频限/日限立即换下一个 key。
    对外保持与 OpenAICompatibleClient 相同的 generate_json 契约。"""

    def __init__(self, clients, backend="zhipu"):
        self.clients = clients
        self.backend = backend
        self.n_keys = len(clients)
        self._lock = threading.Lock()
        self._seq = 0
        self._dead = set()
        self.stats = {"calls": 0, "ok": 0, "rotate_429": 0, "rotate_quota": 0,
                      "exhausted": 0, "pass": 0}

    @property
    def exhausted(self):
        return len(self._dead) >= self.n_keys

    def _order(self):
        with self._lock:
            n = self.n_keys
            start = self._seq % n
            self._seq += 1
            alive = [i for i in range(n) if i not in self._dead]
        alive.sort(key=lambda i: (i - start) % self.n_keys)
        return alive

    def generate_json(self, prompt, system=None, max_output_tokens=2048, retries=5):
        errs = []
        tried = 0
        rate_errs = 0
        for idx in self._order():
            c = self.clients[idx]
            tried += 1
            try:
                r = c.generate_json(prompt, system=system,
                                    max_output_tokens=max_output_tokens, retries=retries)
                with self._lock:
                    self.stats["calls"] += 1
                    self.stats["ok"] += 1
                return r
            except RateLimited as e:
                rate_errs += 1
                with self._lock:
                    self.stats["rotate_429"] += 1
                errs.append("k%d rate:%s" % (idx, str(e)[:60]))
            except DailyQuotaExhausted as e:
                with self._lock:
                    if idx not in self._dead:
                        self._dead.add(idx)
                        self.stats["rotate_quota"] += 1
                        self.stats["exhausted"] = len(self._dead)
                        self.stats["pass"] += 1
                errs.append("k%d quota:%s" % (idx, str(e)[:60]))
        if tried == 0:
            raise DailyQuotaExhausted("ALL_KEYS_QUOTA_EXHAUSTED: " + " | ".join(errs)[:300])
        if rate_errs == tried and tried == self.n_keys - len(self._dead):
            # 所有存活 key 同时频限：稍等再抛，由上层重试/降速
            time.sleep(1.5 + random.uniform(0, 1.0))
            raise RateLimited("ALL_KEYS_RATE_LIMITED: " + " | ".join(errs)[:300])
        if self.exhausted:
            raise DailyQuotaExhausted("ALL_KEYS_QUOTA_EXHAUSTED: " + " | ".join(errs)[:300])
        raise RuntimeError("ROTATE_ALL_FAILED: " + " | ".join(errs)[:300])


_POOL_LOCK = threading.Lock()
_POOL_CACHE = {}


def _zhipu_url():
    return "https://open.bigmodel.cn/api/paas/v4/chat/completions"


def get_client(backend="zhipu", min_interval=0.2):
    if backend == "gemini":
        return GeminiClient(min_interval=min_interval)
    if backend == "zhipu":
        keys = load_zhipu_keys()
        if len(keys) >= 2:
            # 池按 (backend, min_interval) 缓存：同一进程多线程共享同一轮换池
            ck = ("zhipu", round(float(min_interval), 3))
            with _POOL_LOCK:
                pool = _POOL_CACHE.get(ck)
                if pool is None:
                    clients = [
                        OpenAICompatibleClient("zhipu", "glm-4-flash", k, _zhipu_url(),
                                               min_interval=min_interval, fail_fast_429=True)
                        for k in keys
                    ]
                    pool = RotatingClient(clients, "zhipu")
                    _POOL_CACHE[ck] = pool
                return pool
        return OpenAICompatibleClient(
            "zhipu", "glm-4-flash", keys[0], _zhipu_url(),
            min_interval=min_interval)
    if backend == "groq":
        return OpenAICompatibleClient(
            "groq", "openai/gpt-oss-120b", load_groq_key(),
            "https://api.groq.com/openai/v1/chat/completions",
            min_interval=min_interval)
    raise RuntimeError("UNKNOWN_BACKEND: " + backend)


def get_client_with_fallback(order, min_interval=0.2):
    """按优先级返回首个可用客户端；全部失败时输出原始报错。"""
    errs = []
    for b in order:
        try:
            c = get_client(b, min_interval=min_interval)
            return c, b
        except Exception as e:
            errs.append("%s: %s" % (b, e))
    raise RuntimeError("ALL_BACKENDS_UNAVAILABLE: " + " | ".join(errs))
