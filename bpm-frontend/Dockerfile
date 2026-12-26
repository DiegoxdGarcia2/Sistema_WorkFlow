# Stage 1: Build the Angular application
FROM node:20-alpine as build
WORKDIR /app
COPY package*.json ./
RUN npm ci --legacy-peer-deps
COPY . .
RUN npx ng build --configuration production

# Stage 2: Serve with non-root Nginx
FROM nginx:alpine
# Copy the build output from the previous stage
COPY --from=build /app/dist/bpm-frontend/browser /usr/share/nginx/html
# Copy custom nginx configuration
COPY nginx.conf /etc/nginx/conf.d/default.conf

RUN sed -E -i 's|^pid[[:space:]]+.*|pid /tmp/nginx.pid;|g; /^user /d' /etc/nginx/nginx.conf \
    && (grep -q '^pid ' /etc/nginx/nginx.conf || sed -i '1i pid /tmp/nginx.pid;' /etc/nginx/nginx.conf) \
    && chown -R nginx:nginx /usr/share/nginx/html /var/cache/nginx /var/log/nginx /etc/nginx/conf.d

USER nginx

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -qO- "http://127.0.0.1:${PORT:-8080}/" >/dev/null || exit 1

CMD sh -c "sed -i 's|listen PORT;|listen '\"${PORT:-8080}\"';|g; s|BACKEND_URL|'\"${BACKEND_URL:-http://backend-core:8080}\"'|g; s|ONLYOFFICE_URL|'\"${ONLYOFFICE_URL:-http://onlyoffice:80}\"'|g' /etc/nginx/conf.d/default.conf && nginx -g 'daemon off;'"
