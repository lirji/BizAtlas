FROM docker.elastic.co/elasticsearch/elasticsearch:9.4.8
ARG SMARTCN_OFFLINE=0
RUN --mount=type=bind,target=/build-input \
    if [ "$SMARTCN_OFFLINE" = 1 ]; then \
        bin/elasticsearch-plugin install --batch file:///build-input/analysis-smartcn.zip; \
    else \
        bin/elasticsearch-plugin install --batch analysis-smartcn; \
    fi
