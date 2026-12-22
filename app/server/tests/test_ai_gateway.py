"""The exact requests the AI gateway sends to Azure OpenAI (both address forms) and to OpenAI, checked against a fake
provider: headers, address, body, and the fallbacks when a model refuses a parameter. No network, no cost."""
import asyncio
import json

import httpx
import pytest

from takt_server.ai import Gateway, ProviderError
from takt_server.config import AiConfig

REPLY = {"choices": [{"message": {"content": '{"tasks": []}'}}], "usage": {"prompt_tokens": 120, "completion_tokens": 9}}
MSGS = [{"role": "system", "content": "s"}, {"role": "user", "content": "завтра в 10 к врачу"}]


def run(cfg, handler, json_mode=True):
    seen = []

    def h(req: httpx.Request):
        seen.append(req)
        return handler(req, len(seen))

    async def go():
        async with httpx.AsyncClient(transport=httpx.MockTransport(h)) as c:
            return await Gateway(c).chat(cfg, MSGS, 400, json_mode)
    return asyncio.run(go()), seen


def ok(_req, _n):
    return httpx.Response(200, json=REPLY)


def test_azure_classic_deployment_address(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "azure-key-for-test")
    url = "https://takt-ai.openai.azure.com/openai/deployments/takt-mini/chat/completions?api-version=2024-10-21"
    (text, tin, tout), seen = run(AiConfig(provider="azure", url=url, model="takt-mini"), ok)
    r = seen[0]
    assert str(r.url) == url
    assert r.headers["api-key"] == "azure-key-for-test" and "authorization" not in r.headers
    body = json.loads(r.content)
    assert "model" not in body  # the deployment is in the address
    assert body["max_completion_tokens"] == 400 and "max_tokens" not in body
    assert body["response_format"] == {"type": "json_object"} and body["messages"] == MSGS
    assert (text, tin, tout) == ('{"tasks": []}', 120, 9)


def test_azure_v1_address_sends_the_deployment_as_model(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "azure-key-for-test")
    url = "https://takt-ai.openai.azure.com/openai/v1/chat/completions"
    _, seen = run(AiConfig(provider="azure", url=url, model="takt-mini"), ok)
    body = json.loads(seen[0].content)
    assert body["model"] == "takt-mini" and seen[0].headers["api-key"] == "azure-key-for-test"


def test_openai_bearer_and_model(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "sk-test")
    _, seen = run(AiConfig(provider="openai", url="https://api.openai.com/v1/chat/completions", model="gpt-4.1-nano"), ok)
    r = seen[0]
    assert r.headers["authorization"] == "Bearer sk-test" and "api-key" not in r.headers
    body = json.loads(r.content)
    assert body["model"] == "gpt-4.1-nano" and body["max_completion_tokens"] == 400 and body["temperature"] == 0


def test_compatible_server_gets_max_tokens(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "k")
    _, seen = run(AiConfig(provider="compatible", url="https://llm.example/v1/chat/completions", model="m"), ok)
    body = json.loads(seen[0].content)
    assert body["max_tokens"] == 400 and "max_completion_tokens" not in body


def test_a_model_that_refuses_temperature_is_asked_again_without_it(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "sk-test")

    def h(req, n):
        if n == 1:
            return httpx.Response(400, json={"error": {"message": "Unsupported value: 'temperature' does not support 0 with this model."}})
        return httpx.Response(200, json=REPLY)
    (text, _, _), seen = run(AiConfig(provider="openai", url="https://api.openai.com/v1/chat/completions", model="gpt-5-nano"), h)
    assert len(seen) == 2 and "temperature" not in json.loads(seen[1].content) and text


def test_errors_never_pass_the_provider_text_on(monkeypatch):
    monkeypatch.setenv("TAKT_AI_KEY", "sk-test")
    cfg = AiConfig(provider="openai", url="https://api.openai.com/v1/chat/completions", model="x")
    for status, ours in ((401, 502), (429, 503), (500, 502)):
        with pytest.raises(ProviderError) as e:
            run(cfg, lambda req, n, s=status: httpx.Response(s, json={"error": {"message": "secret detail sk-test"}}))
        assert e.value.status == ours and "sk-test" not in str(e.value.args)
    with pytest.raises(ProviderError):  # one retry at most, never a loop
        run(cfg, lambda req, n: httpx.Response(400, json={"error": {"message": "temperature response_format"}}))
