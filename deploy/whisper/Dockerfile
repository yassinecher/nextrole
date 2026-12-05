# Voice to text, a sidecar of the ai pod. The model is in the image: no download at run time.
# The code comes from the chart: Helm mounts it over /app/server.py, so a change needs no new image.
#   docker build -t nextrole.local/whisper:small-3 -f deploy/whisper/Dockerfile deploy/helm/service/files/whisper
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1
# requests: faster-whisper 1.1.1 imports it, newer huggingface-hub no longer brings it
RUN pip install --root-user-action=ignore "faster-whisper==1.1.1" "requests>=2.32,<3"
RUN python -c "from faster_whisper import download_model; download_model('small', output_dir='/models/small')" \
 && rm -rf /root/.cache

COPY server.py /app/server.py
ENV HF_HUB_OFFLINE=1 WHISPER_MODEL_DIR=/models/small OMP_NUM_THREADS=2
USER 1000:1000
EXPOSE 9000
CMD ["python", "/app/server.py"]
