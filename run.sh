#!/bin/bash
echo "Starting Mutex Backend (Spring Boot)..."

# Load environment variables from .env if it exists
if [ -f .env ]; then
  echo "Loading environment variables from .env..."
  set -a
  source .env
  set +a
else
  echo "No .env file found in backend directory. Proceeding with defaults."
fi

cd main || { echo "main directory not found!"; exit 1; }

# Make the wrapper executable just in case
chmod +x mvnw

# Start the application using maven wrapper
./mvnw spring-boot:run
