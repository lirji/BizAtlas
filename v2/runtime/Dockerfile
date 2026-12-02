FROM eclipse-temurin:21.0.13.1_2-jre-noble@sha256:4a673699672c04b06a19246c9e8e9ddfc2ef1bfc92a9a0848700703029a4f28b

ARG BIZATLAS_SERVICE
ARG BIZATLAS_ARTIFACT_SHA256
LABEL org.opencontainers.image.title="BizAtlas V2 ${BIZATLAS_SERVICE}" \
      io.bizatlas.artifact-sha256="${BIZATLAS_ARTIFACT_SHA256}"

WORKDIR /opt/bizatlas
COPY --chown=10001:10001 service.jar /opt/bizatlas/service.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/opt/bizatlas/service.jar"]
CMD []
