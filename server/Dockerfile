FROM node:22-alpine
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY server.mjs worker.js ./
ENV PORT=8787 DATA_DIR=/app/data
VOLUME ["/app/data"]
EXPOSE 8787
CMD ["node", "server.mjs"]
