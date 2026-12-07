FROM node:20-alpine

WORKDIR /app

COPY package.json server.js ./

ENV HOST=0.0.0.0
ENV PORT=8080
ENV NODE_ENV=production
ENV FIREBASE_PROJECT_ID=gen-lang-client-0804225082
ENV FIRESTORE_DATABASE_ID=ai-studio-android-smartbui-fa34dd04-196a-4ee1-b3a6-218cf073a6e5

EXPOSE 8080

CMD ["node", "server.js"]
