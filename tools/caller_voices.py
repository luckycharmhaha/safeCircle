"""
Makes the fake-call voice clips with ElevenLabs, once, on this PC. The app then just plays them.

The API key is read from local.properties (git-ignored):   ELEVENLABS_API_KEY=...
The callers' lines are read from app/src/main/java/com/safecircle/app/data/FakeCall.kt,
so the Kotlin file stays the only place the words are written.

  python tools/caller_voices.py list female        # Indian-accent voices in the ElevenLabs library
  python tools/caller_voices.py list male
  python tools/caller_voices.py use mom <public_owner_id> <voice_id>   # add to your account, remember for Mom
  python tools/caller_voices.py generate [--force]  # write app/src/main/res/raw/fakecall_<caller>_<n>.mp3

Only the generic script lines are sent to ElevenLabs: nothing about the user.
"""
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "app/src/main/java/com/safecircle/app/data/FakeCall.kt"
RAW = ROOT / "app/src/main/res/raw"
CHOICES = ROOT / "tools/caller_voices.json"
API = "https://api.elevenlabs.io"
MODEL = "eleven_multilingual_v2"


def api_key() -> str:
    for line in (ROOT / "local.properties").read_text(encoding="utf-8").splitlines():
        if line.strip().startswith("ELEVENLABS_API_KEY="):
            return line.split("=", 1)[1].strip()
    sys.exit("Add ELEVENLABS_API_KEY=... to local.properties first.")


def request(method: str, path: str, body=None, query=None) -> bytes:
    url = API + path + ("?" + urllib.parse.urlencode(query) if query else "")
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        "xi-api-key": api_key(), "Content-Type": "application/json", "User-Agent": "caller-voices-script",
    })
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        sys.exit(f"ElevenLabs said {e.code}: {e.read().decode(errors='replace')[:400]}")


def callers() -> dict[str, list[str]]:
    """{caller id: [lines]} parsed from FakeCall.kt."""
    src = KOTLIN.read_text(encoding="utf-8")
    out = {}
    for m in re.finditer(r'Caller\(\s*"(\w+)".*?lines\s*=\s*listOf\((.*?)\)\s*,?\s*\)', src, re.S):
        out[m.group(1)] = re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(2))
    if not out:
        sys.exit("Couldn't read the callers from FakeCall.kt")
    return out


def load_choices() -> dict:
    return json.loads(CHOICES.read_text(encoding="utf-8")) if CHOICES.exists() else {}


def cmd_list(gender: str):
    res = json.loads(request("GET", "/v1/shared-voices", query={
        "page_size": 30, "language": "en", "accent": "indian", "gender": gender, "sort": "usage_character_count_1y",
    }))
    for v in res.get("voices", []):
        print(f"{v['name']}  [{v.get('age', '')}, {v.get('use_case', '')}]")
        print(f"   owner={v['public_owner_id']}  voice={v['voice_id']}")
        print(f"   {(v.get('description') or '')[:120]}")
        print(f"   preview: {v.get('preview_url')}")


def cmd_use(caller: str, owner: str, voice_id: str):
    if caller not in callers():
        sys.exit(f"Unknown caller {caller}. Known: {', '.join(callers())}")
    res = json.loads(request("POST", f"/v1/voices/add/{owner}/{voice_id}", {"new_name": f"SafeCircle {caller}"}))
    choices = load_choices()
    choices[caller] = res["voice_id"]  # the id in your own library
    CHOICES.write_text(json.dumps(choices, indent=2) + "\n", encoding="utf-8")
    print(f"{caller} -> {res['voice_id']}")


def cmd_generate(force: bool):
    choices = load_choices()
    RAW.mkdir(parents=True, exist_ok=True)
    for caller, lines in callers().items():
        voice = choices.get(caller)
        if not voice:
            print(f"skip {caller}: no voice chosen (python tools/caller_voices.py use {caller} ...)")
            continue
        for i, text in enumerate(lines):
            out = RAW / f"fakecall_{caller}_{i}.mp3"
            if out.exists() and not force:
                continue
            audio = request("POST", f"/v1/text-to-speech/{voice}", {
                "text": text,
                "model_id": MODEL,
                # Lower stability = more natural, varied delivery, like someone actually talking.
                "voice_settings": {"stability": 0.4, "similarity_boost": 0.8, "style": 0.2},
            }, query={"output_format": "mp3_44100_128"})
            out.write_bytes(audio)
            print(f"wrote {out.relative_to(ROOT)} ({len(audio) // 1024} KB): {text}")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["list"] and len(a) == 2:
        cmd_list(a[1])
    elif a[:1] == ["use"] and len(a) == 4:
        cmd_use(*a[1:])
    elif a[:1] == ["generate"]:
        cmd_generate("--force" in a)
    else:
        print(__doc__)
