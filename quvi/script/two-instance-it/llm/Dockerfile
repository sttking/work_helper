FROM python:3.12-alpine
COPY . /
CMD ["sh", "-c", "python3 -u /fake_anthropic.py 8001 & exec python3 -u /fake_llm.py 8000"]
