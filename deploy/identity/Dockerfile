FROM quay.io/keycloak/keycloak:26.8.3@sha256:d4b6ba7b426d96b94d4b47d631d6eaa435c86a4857785491522aec92c51bc222
COPY --chown=1000:0 mobimarkt-realm.json /opt/keycloak/data/import/mobimarkt-realm.json
EXPOSE 8080
CMD ["start", "--import-realm"]
