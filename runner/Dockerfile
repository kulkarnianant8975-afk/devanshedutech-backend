# The runner service: takes jobs over HTTP from the website's server and starts sandboxes.
# It needs the Docker socket, which is why it is its own small service and the website is not
# given that power.
FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends docker-cli && rm -rf /var/lib/apt/lists/* \
 && pip install --no-cache-dir "psycopg[binary]==3.2.3"
WORKDIR /srv
COPY runner.py /srv/runner.py
COPY sandbox-ds/kernel.py /srv/kernel.py
EXPOSE 8090
CMD ["python", "-u", "/srv/runner.py"]
