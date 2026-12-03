package bizatlas.v2.catalog;

/** 目录查询投影。只有发行无对应模块时模块键为空，读取层将其转为未找到。 */
record CatalogEntry(int sequence, String sourceSha256, String topic, String moduleKey, String title, String summary) {}
