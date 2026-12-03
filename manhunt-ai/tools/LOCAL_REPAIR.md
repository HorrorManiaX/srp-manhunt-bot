# ManhuntAI local engineering agent
This replaces the optional Codex candidate worker. The Minecraft JAR's in-game
adaptive learner continues independently, with no paid inference service.

## Install on a development worker
Use Python 3.10+, Git, and a local Ollama instance. No Python packages or account
tokens are required. On the machine running Ollama, disable cloud features
(OLLAMA_NO_CLOUD=1 on the Ollama server process), and restart that service.
Install one of these local models:
- `ollama pull qwen3-coder:30b` (preferred; ~19 GB model weights plus runtime memory)
- `ollama pull qwen2.5-coder:32b` (~20 GB weights)
- `ollama pull qwen2.5-coder:14b` (~9 GB weights)
- `ollama pull qwen2.5-coder:7b` (~4.7 GB weights)

Use a separate machine if the Minecraft host has insufficient RAM/VRAM.
Do not place API keys or subscription credentials in this worker.
The worker uses only 127.0.0.1:11434 and rejects redirects, proxies, unapproved
models and reported cloud-model metadata. It does not download models itself.

## Run
With a checkout of the manhunt-ai branch, and a current read-only mirror of
the server's logs/manhunt-ai-debug.jsonl, run from the checkout:
```sh
python3 manhunt-ai/tools/local_repair.py --repo . --log /path/to/manhunt-ai-debug.jsonl --out /path/to/candidates --watch
```
For a dry run of the incident detector, add `--dry-run` and omit `--watch`.
Use `--model qwen2.5-coder:7b` to explicitly limit memory use.
If `--model auto` is used (default), it chooses the first verified installed
model in the preference order above. No automatic fallback to external services.

The worker scans at five-minute intervals, and uses a six-hour default cooldown
between engineering attempts. A candidate is only attempted for repeated failure
across multiple skills. It reads tracked source from Git, sends only structured
numeric outcome evidence and relevant code to local Ollama, validates exact
source edits, and checks the patch in a temporary directory. It does not modify
the checkout, the running game, or any tests; it does not push, build or deploy
untrusted Java automatically. The output is a .patch and a JSON report. Review
and apply candidates in an isolated branch; run existing CI and a gameplay
regression before releasing them. A successful apply check is not a successful build.

Offline worker tests:
```sh
python3 manhunt-ai/tools/test_local_repair.py
```
