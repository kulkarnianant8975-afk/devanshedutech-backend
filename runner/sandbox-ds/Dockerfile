# The image data science notebooks run in. Versions are pinned so a result can be reproduced.
FROM python:3.12-slim
RUN pip install --no-cache-dir numpy==2.1.3 scipy==1.14.1 pandas==2.2.3 matplotlib==3.9.2 seaborn==0.13.2 scikit-learn==1.5.2 \
 && rm -rf /root/.cache
COPY kernel.py /opt/kernel.py
RUN chmod 0444 /opt/kernel.py
ENV MPLBACKEND=Agg PYTHONDONTWRITEBYTECODE=1
USER 65534:65534
WORKDIR /work
CMD ["sleep", "3600"]
