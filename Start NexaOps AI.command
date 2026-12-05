#!/bin/bash
# Start the AI side of NexaOps on this Mac: Ollama, the AI service and the ngrok tunnel.
# Double-click this file in Finder. Keep the window that opens: closing it stops the AI service.
cd "$(dirname "$0")" || exit 1
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

pause_and_exit() { echo; read -r -p "Press Return to close this window." _; exit "${1:-1}"; }
ollama_up() { curl -s --max-time 2 http://127.0.0.1:11434/api/version >/dev/null 2>&1; }

echo "Starting NexaOps AI ..."
echo

# 1. Ollama: open the app if it is not running yet.
if ! ollama_up; then
  open -a Ollama >/dev/null 2>&1 || { echo "Ollama is not installed. Install it from ollama.com, then try again."; pause_and_exit; }
  for _ in $(seq 1 30); do ollama_up && break; sleep 1; done
fi
if ollama_up; then
  echo "  Ollama ......... running"
else
  echo "  Ollama did not start. Open the Ollama app, then double-click this file again."
  pause_and_exit
fi

# 2. ngrok: one tunnel per account, so reuse it when it is already running.
if pgrep -f "ngrok http" >/dev/null 2>&1; then
  echo "  ngrok .......... already running"
else
  mkdir -p "$HOME/.nexaops/logs"
  nohup ngrok http 8001 --log=stdout >"$HOME/.nexaops/logs/ngrok.log" 2>&1 &
  sleep 3
  if pgrep -f "ngrok http" >/dev/null 2>&1; then
    echo "  ngrok .......... started"
  else
    echo "  ngrok did not start. Details are in $HOME/.nexaops/logs/ngrok.log"
    pause_and_exit
  fi
fi

# 3. AI service: stop any older copy, then run a fresh one in this window.
pkill -f "uvicorn app.main:app" >/dev/null 2>&1 && sleep 1
# Everything the AI service prints is also saved to data/logs/ai-service.log (git ignores data/),
# so a failed answer can be traced afterwards. A new file is started once it passes 5 MB.
LOG_FILE="$PWD/data/logs/ai-service.log"
mkdir -p "$(dirname "$LOG_FILE")"
if [[ -f "$LOG_FILE" ]] && (( $(wc -c <"$LOG_FILE") > 5000000 )); then mv -f "$LOG_FILE" "$LOG_FILE.1"; fi
echo "  AI service ..... starting"
echo
echo "Keep this window open. In the app, open System health and click Refresh: every row should say Available."
echo "To stop, close this window or double-click Stop NexaOps AI."
echo "The AI service log is saved in data/logs/ai-service.log."
echo
export PYTHONUNBUFFERED=1
exec > >(tee -a "$LOG_FILE") 2>&1
echo "===== AI service started $(date '+%Y-%m-%d %H:%M:%S %Z') ====="
exec scripts/start-ai-service.sh
