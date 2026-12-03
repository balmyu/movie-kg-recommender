# 基于 Neo4j 的电影推荐系统

这是一个正在从 Neo4j 官方 Movies 示例改造而来的可解释电影推荐系统。项目使用用户评分、电影类型和标签构建图关系，为后续的内容推荐、协同过滤和混合推荐提供数据基础。

## 当前技术栈

- Java 17
- Spring Boot 3.5
- Spring Data Neo4j
- Neo4j 5
- Maven Wrapper
- JUnit 5、Testcontainers
- MovieLens Latest Small

## 图数据模型

```text
(User)-[:RATED {score, timestamp}]->(Movie)
(User)-[:VOTED {timestamp}]->(Movie)
(User)-[:USED_TAG]->(Tag)<-[:HAS_TAG]-(Movie)
(Movie)-[:IN_GENRE]->(Genre)
(Person)-[:DIRECTED]->(Movie)
(Person)-[:WROTE]->(Movie)
(Person)-[:ACTED_IN {character, creditOrder}]->(Movie)
```

`Movie` 使用 MovieLens 的 `movieId` 作为唯一标识。导入完成后还会保存电影的平均评分、评分人数、总票数、IMDb ID 和 TMDb ID。`Movie.votes` 是 `VOTED` 入向关系数量的缓存值。

## 投票数据兼容

应用启动时默认统一旧版投票数据：删除同一来源对同一电影的重复 `VOTED` 关系，将旧版只保存在 `Movie.votes` 中且无法归属真实用户的票转换为 `LegacyVoter` 匿名投票关系，最后从全部 `VOTED` 关系重新计算 `Movie.votes`。该迁移可以重复执行，不会重复创建历史票。

旧版 `POST /movie/{title}/vote` 接口已移除，所有新投票必须使用带用户身份的接口：

```text
POST /api/users/{userId}/votes/{movieId}
```

如需临时关闭启动迁移，可设置 `VOTE_MIGRATION_ENABLED=false`。

## 环境要求

- JDK 17
- Neo4j 5.x

当前应用不支持 Neo4j 3.5。数据库连接配置全部通过环境变量传入，密码不会提交到仓库。

也可以将 `.env.example` 复制为 `.env` 并填写本机密码。`.env` 已加入 Git 忽略规则，Spring Boot 启动时会自动读取它。

在 PowerShell 中启动应用：

```powershell
$env:NEO4J_URI="bolt://localhost:7687"
$env:NEO4J_USER="neo4j"
$env:NEO4J_PASSWORD="你的本地密码"
.\mvnw.cmd spring-boot:run
```

## 导入 MovieLens 数据

项目期望以下目录结构：

```text
data/ml-latest-small/
  movies.csv
  ratings.csv
  tags.csv
  links.csv
```

MovieLens CSV 不会提交到 Git。首次导入时，在 PowerShell 中执行：

```powershell
$env:NEO4J_URI="bolt://localhost:7687"
$env:NEO4J_USER="neo4j"
$env:NEO4J_PASSWORD="你的本地密码"
$env:MOVIELENS_IMPORT_ENABLED="true"
$env:MOVIELENS_PATH="./data/ml-latest-small"
.\mvnw.cmd spring-boot:run
```

导入器采用批量写入并且可以重复执行，不会主动清空数据库。导入完成后，将 `MOVIELENS_IMPORT_ENABLED` 改回 `false`。

## 批量扩充 IMDb 人物知识图谱

无需手工逐个添加人物节点。导入器使用 `links.csv` 中的 IMDb ID 对齐电影，流式扫描 IMDb 官方压缩文件，只保留当前 MovieLens 电影涉及的人物，并通过批量 Cypher 写入 Neo4j。

从 [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/) 下载以下文件，直接放入 `data/imdb/`，不需要解压：

```text
data/imdb/
  title.basics.tsv.gz
  title.crew.tsv.gz
  title.principals.tsv.gz
  name.basics.tsv.gz
```

确保 MovieLens 已经导入，然后执行：

```powershell
$env:NEO4J_URI="bolt://localhost:7687"
$env:NEO4J_USER="neo4j"
$env:NEO4J_PASSWORD="你的本地密码"
$env:IMDB_IMPORT_ENABLED="true"
$env:IMDB_PATH="./data/imdb"
$env:MOVIELENS_PATH="./data/ml-latest-small"
$env:IMDB_BATCH_SIZE="2000"
$env:IMDB_MAX_CAST_PER_MOVIE="10"
.\mvnw.cmd spring-boot:run
```

`IMDB_MAX_CAST_PER_MOVIE` 控制每部电影最多导入多少名主要演员；导演和编剧不受此限制。导入可重复运行，节点与关系使用 `MERGE` 去重。完成后将 `IMDB_IMPORT_ENABLED` 改回 `false`。IMDb 数据仅允许非商业使用，原始文件已被 Git 忽略，不应提交到仓库。

可以在 Neo4j Browser 中检查数据：

```cypher
MATCH (movie:Movie) RETURN count(movie);
MATCH (:User)-[rating:RATED]->(:Movie) RETURN count(rating);
MATCH ()-[vote:VOTED]->(movie:Movie)
WITH movie, count(vote) AS relationVotes
RETURN movie.movieId, movie.votes, relationVotes
ORDER BY movie.movieId;
MATCH path=(:User)-[:RATED]->(:Movie)-[:IN_GENRE]->(:Genre)
RETURN path LIMIT 25;
```

## 测试

```powershell
.\mvnw.cmd test
```

CSV 解析测试不依赖数据库。Neo4j 集成测试使用 Testcontainers；没有安装 Docker 时会自动跳过。

## 推荐与评估接口

```text
GET /api/users/{userId}/recommendations?limit=12
GET /api/recommendations/metrics?sample=20&k=10
```

推荐接口采用两阶段架构。第一阶段通过类型、标签、共同主创、相似用户和热门口碑五条通道召回候选电影；第二阶段融合内容、协同、知识图谱和热度得分，并使用 MMR 对类型、标签和人物相似度进行多样性重排。导演、编剧、演员默认权重分别为 `1.0 / 0.7 / 0.3`，高产人物还会经过参与作品数量衰减。未导入 IMDb 数据时，共同主创分量自动为 0。

评估接口采用“最近高分多目标留出法”，同时计算混合推荐和热门推荐基线，返回 Recall@K、HitRate@K、NDCG@K、NDCG 相对提升、目录覆盖率与列表内多样性。结果缓存 10 分钟，可通过 `refresh=true` 强制重新计算。

推荐参数均可通过环境变量调整：

```text
RECOMMENDATION_CONTENT_WEIGHT=0.25
RECOMMENDATION_COLLABORATIVE_WEIGHT=0.25
RECOMMENDATION_KNOWLEDGE_WEIGHT=0.15
RECOMMENDATION_POPULARITY_WEIGHT=0.35
RECOMMENDATION_DIRECTOR_WEIGHT=1.0
RECOMMENDATION_WRITER_WEIGHT=0.7
RECOMMENDATION_ACTOR_WEIGHT=0.3
RECOMMENDATION_DIVERSITY_LAMBDA=0.92
RECOMMENDATION_CANDIDATE_POOL_SIZE=120
RECOMMENDATION_CHANNEL_LIMIT=50
```

四个排序权重会自动归一化。`DIVERSITY_LAMBDA` 越接近 `1` 越重视原始相关性，越小越重视推荐列表的差异性。

## 数据来源

开发数据来自 [GroupLens MovieLens Latest Small](https://grouplens.org/datasets/movielens/latest/)，人物扩充数据来自 [IMDb Non-Commercial Datasets](https://developer.imdb.com/non-commercial-datasets/)。使用数据时需要遵守各数据集的许可说明，本仓库不重新分发数据文件。

## 下一阶段

- 电影分页、详情和分类筛选 API
- 用户评分与收藏 API
- 热门推荐和内容相似推荐
- 基于相似用户的图协同过滤
- Vue 3 推荐首页和推荐理由展示
