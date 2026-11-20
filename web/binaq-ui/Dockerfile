FROM node:26-alpine AS build-stage
WORKDIR /app

COPY package*.json ./
RUN npm install

COPY . .
RUN npm run build -- --configuration=production

# Stage 2: Serve the compiled build structure securely over an Nginx proxy container
FROM alpine:3.20

WORKDIR /var/www/angular

COPY --from=build-stage /app/dist/binaq-ui/browser /target-assets

CMD ["sh", "-c", "rm -rf /var/www/angular/* && cp -a /target-assets/. /var/www/angular/ && chmod -R 755 /var/www/angular"]