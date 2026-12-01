FROM node:24-bookworm-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY panel ./panel
RUN npm run build && npm prune --omit=dev --no-audit --no-fund

FROM node:24-bookworm-slim
ENV NODE_ENV=production
WORKDIR /app
COPY --from=build --chown=node:node /app/node_modules ./node_modules
COPY --from=build --chown=node:node /app/dist ./dist
COPY --chown=node:node package.json manifest.json ./
COPY --chown=node:node server ./server
COPY --chown=node:node providers ./providers
COPY --chown=node:node tv ./tv
RUN install -d -o node -g node /app/data
USER node
CMD ["node", "server/index.js"]
