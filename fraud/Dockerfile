# Build from the project root, after training: docker build -f fraud/Dockerfile .
FROM python:3.13-slim
WORKDIR /app
COPY fraud/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && useradd --system keel
COPY fraud/service.py fraud/models.joblib ./
USER keel
ENV OMP_NUM_THREADS=1
CMD ["uvicorn", "service:app", "--host", "0.0.0.0", "--port", "8001", "--workers", "4"]
