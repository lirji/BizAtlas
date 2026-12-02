package bizatlas.v2.catalog;

/** 目录查询的用例投影只公开可溯源的模块元数据。 */
record CatalogEntry(int sequence, String sourceSha256, String topic, String moduleKey, String title, String summary) {}
