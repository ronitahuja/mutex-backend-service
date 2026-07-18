#!/bin/bash
set -e

echo "🚀 Starting Mutex Infrastructure via Docker Compose..."
echo "📊 Streaming backend logs... (Press Ctrl+C to stop all containers)"

# Starts all containers, rebuilds the backend, but only attaches the terminal to the 'backend' service logs.
# Pressing Ctrl+C will gracefully stop the entire docker compose stack.
docker compose up --build --attach backend