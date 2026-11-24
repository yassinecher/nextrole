# The web app's image: the Angular build (npm run build, on the host or in CI with Node 22.22+) and a
# dependency-free Node server. Runs as the image's "node" user (1000).
FROM node:20-alpine
WORKDIR /app
COPY server.mjs ./
COPY dist/web/browser ./browser
USER 1000:1000
ENV PORT=8080 NODE_ENV=production
EXPOSE 8080
CMD ["node", "server.mjs"]
