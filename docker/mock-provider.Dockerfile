# The provided zero-dependency mock provider (scripts/mock_provider.py), unchanged.
FROM python:3.12-slim
WORKDIR /app
COPY scripts/mock_provider.py .
ENV PYTHONUNBUFFERED=1
ENTRYPOINT ["python", "mock_provider.py"]
