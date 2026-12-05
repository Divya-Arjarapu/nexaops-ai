#!/bin/bash
# Stop the AI service and the ngrok tunnel on this Mac. Ollama keeps running.
# Double-click this file in Finder.
if pkill -f "uvicorn app.main:app" >/dev/null 2>&1; then echo "AI service stopped."; else echo "AI service was not running."; fi
if pkill -f "ngrok http" >/dev/null 2>&1; then echo "ngrok stopped."; else echo "ngrok was not running."; fi
echo
echo "Done. You can close this window."
