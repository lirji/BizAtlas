FROM docker.elastic.co/elasticsearch/elasticsearch:9.4.8
RUN --mount=type=bind,target=/build-input \
    if [ -f /build-input/analysis-smartcn.zip ]; then \
        bin/elasticsearch-plugin install --batch file:///build-input/analysis-smartcn.zip; \
    else \
        bin/elasticsearch-plugin install --batch analysis-smartcn; \
    fi
