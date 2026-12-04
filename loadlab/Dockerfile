FROM grafana/k6:1.3.0 AS k6
FROM node:22-alpine
WORKDIR /app
COPY --from=k6 /usr/bin/k6 /usr/local/bin/k6
COPY server.mjs test.js ./
RUN mkdir /reports && chown node:node /reports
USER node
EXPOSE 8090
CMD ["node","server.mjs"]
