FROM python:3.11-slim

WORKDIR /app

# Instalar dependencias del sistema para sklearn, pandas y WeasyPrint
RUN apt-get update && apt-get install -y --no-install-recommends \
    gcc g++ curl libcairo2 libpango-1.0-0 libpangocairo-1.0-0 libgdk-pixbuf-2.0-0 shared-mime-info \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r appuser && useradd -r -g appuser appuser

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

# Eliminar archivos sensibles que no deben estar en la imagen y asignar usuario no-root
RUN rm -f .env .env.example && chown -R appuser:appuser /app

USER appuser

EXPOSE 8000

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${PORT:-8000}/" || exit 1

CMD sh -c "uvicorn main:app --host 0.0.0.0 --port ${PORT:-8000}"
