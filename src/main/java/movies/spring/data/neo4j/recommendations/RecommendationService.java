package movies.spring.data.neo4j.recommendations;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class RecommendationService {

    private static final long METRICS_CACHE_MILLIS = 10 * 60 * 1000;

    private final Driver driver;
    private final DatabaseSelectionProvider databaseSelectionProvider;
    private final RecommendationProperties properties;
    private EvaluationCache evaluationCache;

    public RecommendationService(Driver driver,
                                 DatabaseSelectionProvider databaseSelectionProvider,
                                 RecommendationProperties properties) {
        this.driver = driver;
        this.databaseSelectionProvider = databaseSelectionProvider;
        this.properties = properties;
    }

    public List<RecommendationDto> recommend(long userId, int requestedLimit) {
        return recommend(userId, requestedLimit, List.of());
    }

    public synchronized EvaluationMetricsDto evaluate(int requestedUsers, int requestedCutoff, boolean refresh) {
        int sampleSize = Math.max(1, Math.min(requestedUsers, 50));
        int cutoff = Math.max(1, Math.min(requestedCutoff, 50));
        long now = System.currentTimeMillis();
        if (!refresh && evaluationCache != null
                && evaluationCache.sampleSize() == sampleSize
                && evaluationCache.cutoff() == cutoff
                && now - evaluationCache.createdAt() < METRICS_CACHE_MILLIS) {
            return evaluationCache.metrics();
        }

        List<HeldOutRatings> heldOutRatings;
        long catalogSize;
        try (Session session = sessionFor(database())) {
            heldOutRatings = session.executeRead(tx -> tx.run("""
                MATCH (user:User)-[allRating:RATED]->(:Movie)
                WITH user, count(allRating) AS ratingCount
                WHERE ratingCount >= 20
                MATCH (user)-[positive:RATED]->(movie:Movie)
                WHERE positive.score >= 4.0
                WITH user, ratingCount, positive, movie
                ORDER BY user.userId, positive.timestamp DESC
                WITH user, ratingCount, collect(movie.movieId)[0..5] AS movieIds
                WHERE size(movieIds) >= 2
                RETURN user.userId AS userId, movieIds
                ORDER BY ratingCount DESC, user.userId
                LIMIT $sampleSize
                """, Map.of("sampleSize", sampleSize)).list(record -> new HeldOutRatings(
                    record.get("userId").asLong(),
                    record.get("movieIds").asList(Value::asLong)
            )));
            catalogSize = session.executeRead(tx -> tx.run("""
                MATCH (movie:Movie)
                WHERE movie.movieId IS NOT NULL AND coalesce(movie.ratingCount, 0) > 0
                RETURN count(movie) AS catalogSize
                """).single().get("catalogSize").asLong());
        }

        if (heldOutRatings.isEmpty() || catalogSize == 0) {
            var empty = new EvaluationMetricsDto(
                    cutoff, 0, 0, 0, 0, 0, 0, 0, catalogSize,
                    0, 0, 0, 0, evaluationProtocol(sampleSize)
            );
            evaluationCache = new EvaluationCache(sampleSize, cutoff, now, empty);
            return empty;
        }

        double recallTotal = 0;
        double hitRateTotal = 0;
        double ndcgTotal = 0;
        double diversityTotal = 0;
        double popularityRecallTotal = 0;
        double popularityHitRateTotal = 0;
        double popularityNdcgTotal = 0;
        Set<Long> coveredMovies = new HashSet<>();

        for (HeldOutRatings heldOut : heldOutRatings) {
            var recommendations = recommend(heldOut.userId(), cutoff, heldOut.movieIds());
            var popularityBaseline = popularRecommendations(heldOut.userId(), cutoff, heldOut.movieIds());
            Set<Long> relevantMovies = new HashSet<>(heldOut.movieIds());

            var hybridResult = evaluateRanking(recommendations, relevantMovies, cutoff);
            var popularityResult = evaluateRanking(popularityBaseline, relevantMovies, cutoff);
            recallTotal += hybridResult.recall();
            hitRateTotal += hybridResult.hitRate();
            ndcgTotal += hybridResult.ndcg();
            diversityTotal += intraListDiversity(recommendations);
            popularityRecallTotal += popularityResult.recall();
            popularityHitRateTotal += popularityResult.hitRate();
            popularityNdcgTotal += popularityResult.ndcg();
            recommendations.forEach(recommendation -> coveredMovies.add(recommendation.movieId()));
        }

        int evaluatedUsers = heldOutRatings.size();
        double hybridNdcg = ndcgTotal / evaluatedUsers;
        double popularityNdcg = popularityNdcgTotal / evaluatedUsers;
        double lift = popularityNdcg == 0 ? 0 : (hybridNdcg - popularityNdcg) / popularityNdcg;
        var metrics = new EvaluationMetricsDto(
                cutoff,
                evaluatedUsers,
                recallTotal / evaluatedUsers,
                hitRateTotal / evaluatedUsers,
                hybridNdcg,
                diversityTotal / evaluatedUsers,
                coveredMovies.size() / (double) catalogSize,
                coveredMovies.size(),
                catalogSize,
                popularityRecallTotal / evaluatedUsers,
                popularityHitRateTotal / evaluatedUsers,
                popularityNdcg,
                lift,
                evaluationProtocol(sampleSize)
        );
        evaluationCache = new EvaluationCache(sampleSize, cutoff, now, metrics);
        return metrics;
    }

    private List<RecommendationDto> recommend(long userId, int requestedLimit, List<Long> heldOutMovieIds) {
        int limit = Math.max(1, Math.min(requestedLimit, 50));
        Map<String, Object> parameters = rankingParameters(userId, heldOutMovieIds);

        try (Session session = sessionFor(database())) {
            List<RankedCandidate> candidates = session.executeRead(tx -> tx.run("""
                MATCH (target:User {userId: $userId})
                CALL (target) {
                    OPTIONAL MATCH (target)-[rating:RATED]->(liked:Movie)-[:IN_GENRE]->(genre:Genre)
                    WHERE rating.score >= 4.0 AND NOT (liked.movieId IN $heldOutMovieIds)
                    RETURN collect(DISTINCT genre.name) AS favoriteGenres
                }
                CALL (target) {
                    OPTIONAL MATCH (target)-[rating:RATED]->(liked:Movie)-[:HAS_TAG]->(tag:Tag)
                    WHERE rating.score >= 4.0 AND NOT (liked.movieId IN $heldOutMovieIds)
                    RETURN collect(DISTINCT tag.name) AS favoriteTags
                }
                CALL (target) {
                    OPTIONAL MATCH (target)-[rating:RATED]->(liked:Movie)<-[:DIRECTED|WROTE|ACTED_IN]-(person:Person)
                    WHERE rating.score >= 4.0
                      AND NOT (liked.movieId IN $heldOutMovieIds)
                      AND person.imdbId IS NOT NULL
                    RETURN collect(DISTINCT person.imdbId) AS favoritePeople
                }
                CALL (target) {
                    OPTIONAL MATCH (target)-[targetRating:RATED]->(shared:Movie)<-[peerRating:RATED]-(peer:User)
                    WHERE targetRating.score >= 3.5
                      AND peerRating.score >= 3.5
                      AND peer <> target
                      AND NOT (shared.movieId IN $heldOutMovieIds)
                    WITH peer, count(DISTINCT shared) AS commonLikes
                    WHERE peer IS NOT NULL AND commonLikes >= 2
                    ORDER BY commonLikes DESC, peer.userId
                    LIMIT 20
                    RETURN collect({userId: peer.userId, weight: toFloat(commonLikes)}) AS peers
                }
                CALL (target, peers, favoriteGenres, favoriteTags, favoritePeople) {
                    UNWIND favoriteGenres AS genreName
                    MATCH (genre:Genre {name: genreName})<-[:IN_GENRE]-(candidate:Movie)
                    WITH candidate, count(DISTINCT genre) AS overlap
                    RETURN candidate, toFloat(overlap) AS recallSignal
                    ORDER BY recallSignal DESC, candidate.ratingCount DESC
                    LIMIT $channelLimit
                    UNION ALL
                    UNWIND favoriteTags AS tagName
                    MATCH (tag:Tag {name: tagName})<-[:HAS_TAG]-(candidate:Movie)
                    WITH candidate, count(DISTINCT tag) AS overlap
                    RETURN candidate, toFloat(overlap) AS recallSignal
                    ORDER BY recallSignal DESC, candidate.ratingCount DESC
                    LIMIT $channelLimit
                    UNION ALL
                    UNWIND favoritePeople AS personId
                    MATCH (person:Person {imdbId: personId})
                          -[candidateCredit:DIRECTED|WROTE|ACTED_IN]->(candidate:Movie)
                    WITH candidate, person,
                         max(CASE type(candidateCredit)
                             WHEN 'DIRECTED' THEN $directorRoleWeight
                             WHEN 'WROTE' THEN $writerRoleWeight
                             ELSE $actorRoleWeight END) AS roleWeight
                    WITH candidate,
                         sum(roleWeight / sqrt(toFloat(coalesce(person.creditCount, 1)))) AS knowledgeSignal
                    RETURN candidate, knowledgeSignal AS recallSignal
                    ORDER BY recallSignal DESC, candidate.ratingCount DESC
                    LIMIT $channelLimit
                    UNION ALL
                    UNWIND peers AS peerInfo
                    MATCH (peer:User {userId: peerInfo.userId})-[candidateRating:RATED]->(candidate:Movie)
                    WHERE candidateRating.score >= 4.0
                    WITH candidate, sum(peerInfo.weight) AS collaborativeSignal
                    RETURN candidate, collaborativeSignal AS recallSignal
                    ORDER BY recallSignal DESC, candidate.ratingCount DESC
                    LIMIT $channelLimit
                    UNION ALL
                    MATCH (candidate:Movie)
                    WHERE candidate.movieId IS NOT NULL AND coalesce(candidate.ratingCount, 0) > 0
                    WITH candidate,
                         (coalesce(candidate.averageRating, 0.0) / 5.0)
                         * (1.0 - exp(-toFloat(candidate.ratingCount) / 25.0)) AS popularitySignal
                    RETURN candidate, popularitySignal AS recallSignal
                    ORDER BY recallSignal DESC, candidate.ratingCount DESC
                    LIMIT $channelLimit
                }
                WITH target, candidate, favoriteGenres, favoriteTags, favoritePeople, peers,
                     sum(recallSignal) AS recallSignal
                WHERE candidate.movieId IS NOT NULL
                  AND coalesce(candidate.ratingCount, 0) > 0
                  AND NOT EXISTS {
                    MATCH (target)-[:RATED]->(candidate)
                    WHERE NOT (candidate.movieId IN $heldOutMovieIds)
                  }
                WITH target, candidate, favoriteGenres, favoriteTags, favoritePeople, peers, recallSignal
                ORDER BY recallSignal DESC, candidate.ratingCount DESC
                LIMIT $candidatePoolSize
                CALL (candidate) {
                    OPTIONAL MATCH (candidate)-[:IN_GENRE]->(genre:Genre)
                    RETURN collect(DISTINCT genre.name) AS genres
                }
                CALL (candidate) {
                    OPTIONAL MATCH (candidate)-[:HAS_TAG]->(tag:Tag)
                    RETURN collect(DISTINCT tag.name) AS tags
                }
                CALL (candidate) {
                    OPTIONAL MATCH (person:Person)-[credit:DIRECTED|WROTE|ACTED_IN]->(candidate)
                    WHERE person.imdbId IS NOT NULL
                    WITH person, credit
                    RETURN collect(DISTINCT {
                        imdbId: person.imdbId,
                        name: coalesce(person.name, person.imdbId),
                        role: type(credit),
                        creditCount: coalesce(person.creditCount, 1)
                    }) AS people
                }
                CALL (candidate, peers) {
                    UNWIND peers AS peerInfo
                    MATCH (peer:User {userId: peerInfo.userId})-[candidateRating:RATED]->(candidate)
                    WHERE candidateRating.score >= 4.0
                    RETURN coalesce(sum(peerInfo.weight), 0.0) AS collaborativeWeight,
                           count(candidateRating) AS similarUserLikes
                }
                WITH candidate, genres, tags, people, favoriteGenres, favoriteTags, favoritePeople,
                     collaborativeWeight, similarUserLikes,
                     [genre IN genres WHERE genre IN favoriteGenres] AS matchedGenres,
                     [tag IN tags WHERE tag IN favoriteTags] AS matchedTags,
                     [person IN people WHERE person.imdbId IN favoritePeople] AS matchedPeople,
                     (coalesce(candidate.averageRating, 0.0) / 5.0)
                       * (1.0 - exp(-toFloat(coalesce(candidate.ratingCount, 0)) / 25.0)) AS ratingPopularity,
                     (1.0 - exp(-toFloat(coalesce(candidate.votes, 0)) / 10.0)) AS votePopularity
                WITH candidate, genres, tags, people, matchedGenres, matchedTags, matchedPeople,
                     similarUserLikes, ratingPopularity, votePopularity,
                     CASE WHEN size(matchedGenres) + size(matchedTags) >= 4 THEN 1.0
                          ELSE (size(matchedGenres) + size(matchedTags)) / 4.0 END AS contentScore,
                     reduce(total = 0.0, person IN matchedPeople |
                         total + CASE person.role
                             WHEN 'DIRECTED' THEN $directorRoleWeight
                             WHEN 'WROTE' THEN $writerRoleWeight
                             ELSE $actorRoleWeight END
                         / sqrt(toFloat(person.creditCount))) AS rawKnowledgeScore,
                     CASE WHEN collaborativeWeight >= 12.0 THEN 1.0
                          ELSE collaborativeWeight / 12.0 END AS collaborativeScore
                WITH candidate, genres, tags, people, matchedGenres, matchedTags, matchedPeople,
                     similarUserLikes, contentScore, collaborativeScore,
                     CASE WHEN rawKnowledgeScore >= 0.8 THEN 1.0
                          ELSE rawKnowledgeScore / 0.8 END AS knowledgeScore,
                     0.8 * ratingPopularity + 0.2 * votePopularity AS popularityScore
                WITH candidate, genres, tags, people, matchedGenres, matchedTags, matchedPeople, similarUserLikes,
                     $contentWeight * contentScore
                       + $collaborativeWeight * collaborativeScore
                       + $knowledgeWeight * knowledgeScore
                       + $popularityWeight * popularityScore AS score
                RETURN candidate.movieId AS movieId,
                       candidate.title AS title,
                       candidate.released AS released,
                       candidate.averageRating AS averageRating,
                       coalesce(candidate.ratingCount, 0) AS ratingCount,
                       coalesce(candidate.votes, 0) AS votes,
                       score, genres, tags,
                       [person IN people | person.imdbId] AS personIds,
                       matchedGenres, matchedTags, matchedPeople, similarUserLikes
                ORDER BY score DESC, ratingCount DESC, title
                """, parameters).list(this::toRankedCandidate));
            return diversify(candidates, limit);
        }
    }

    private List<RecommendationDto> popularRecommendations(long userId,
                                                            int limit,
                                                            List<Long> heldOutMovieIds) {
        try (Session session = sessionFor(database())) {
            return session.executeRead(tx -> tx.run("""
                MATCH (target:User {userId: $userId})
                MATCH (candidate:Movie)
                WHERE candidate.movieId IS NOT NULL
                  AND coalesce(candidate.ratingCount, 0) > 0
                  AND NOT EXISTS {
                    MATCH (target)-[:RATED]->(candidate)
                    WHERE NOT (candidate.movieId IN $heldOutMovieIds)
                  }
                CALL (candidate) {
                    OPTIONAL MATCH (candidate)-[:IN_GENRE]->(genre:Genre)
                    RETURN collect(DISTINCT genre.name) AS genres
                }
                WITH candidate, genres,
                     (coalesce(candidate.averageRating, 0.0) / 5.0)
                       * (1.0 - exp(-toFloat(candidate.ratingCount) / 25.0)) AS score
                RETURN candidate.movieId AS movieId,
                       candidate.title AS title,
                       candidate.released AS released,
                       candidate.averageRating AS averageRating,
                       candidate.ratingCount AS ratingCount,
                       coalesce(candidate.votes, 0) AS votes,
                       score, genres
                ORDER BY score DESC, ratingCount DESC, title
                LIMIT $limit
                """, Map.of(
                    "userId", userId,
                    "heldOutMovieIds", heldOutMovieIds,
                    "limit", limit
            )).list(record -> {
                double averageRating = record.get("averageRating").isNull()
                        ? 0 : record.get("averageRating").asDouble();
                long ratingCount = record.get("ratingCount").asLong();
                return new RecommendationDto(
                        record.get("movieId").asLong(),
                        record.get("title").asString(),
                        record.get("released").isNull() ? null : record.get("released").asInt(),
                        record.get("averageRating").isNull() ? null : averageRating,
                        ratingCount,
                        record.get("votes").asLong(),
                        record.get("score").asDouble(),
                        "POPULARITY_BASELINE",
                        strings(record.get("genres")),
                        List.of(String.format(Locale.ROOT, "热门口碑基线：平均 %.1f 分，共 %d 条评分", averageRating, ratingCount))
                );
            }));
        }
    }

    private Map<String, Object> rankingParameters(long userId, List<Long> heldOutMovieIds) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("userId", userId);
        parameters.put("heldOutMovieIds", heldOutMovieIds);
        parameters.put("candidatePoolSize", properties.candidatePoolSize());
        parameters.put("channelLimit", properties.channelLimit());
        parameters.put("contentWeight", properties.normalizedContentWeight());
        parameters.put("collaborativeWeight", properties.normalizedCollaborativeWeight());
        parameters.put("knowledgeWeight", properties.normalizedKnowledgeWeight());
        parameters.put("popularityWeight", properties.normalizedPopularityWeight());
        parameters.put("directorRoleWeight", properties.directorRoleWeight());
        parameters.put("writerRoleWeight", properties.writerRoleWeight());
        parameters.put("actorRoleWeight", properties.actorRoleWeight());
        return parameters;
    }

    private RankedCandidate toRankedCandidate(Record record) {
        List<String> genres = strings(record.get("genres"));
        List<String> tags = strings(record.get("tags"));
        List<String> personIds = strings(record.get("personIds"));
        List<String> matchedGenres = strings(record.get("matchedGenres"));
        List<String> matchedTags = strings(record.get("matchedTags"));
        List<PersonMatch> matchedPeople = personMatches(record.get("matchedPeople"));
        long similarUserLikes = record.get("similarUserLikes").asLong();
        List<String> reasons = new ArrayList<>();

        if (!matchedGenres.isEmpty()) {
            reasons.add("匹配你偏好的" + String.join("、", matchedGenres.stream().limit(3).toList()) + "类型");
        }
        if (!matchedPeople.isEmpty()) {
            var peopleReason = matchedPeople.stream()
                    .sorted(Comparator.comparingDouble((PersonMatch person) -> roleWeight(person.role())).reversed())
                    .limit(2)
                    .map(person -> roleLabel(person.role()) + " " + person.name())
                    .toList();
            reasons.add("延续你喜欢作品的主创：" + String.join("、", peopleReason));
        }
        if (!matchedTags.isEmpty()) {
            reasons.add("与你喜欢的标签“" + String.join("、", matchedTags.stream().limit(2).toList()) + "”相似");
        }
        if (similarUserLikes > 0 && reasons.size() < 3) {
            reasons.add(similarUserLikes + " 位兴趣相近的用户给出了高分");
        }

        double averageRating = record.get("averageRating").isNull()
                ? 0.0 : record.get("averageRating").asDouble();
        long ratingCount = record.get("ratingCount").asLong();
        if (reasons.isEmpty()) {
            reasons.add(String.format(Locale.ROOT, "热门口碑：平均 %.1f 分，共 %d 条评分", averageRating, ratingCount));
        }
        else if (reasons.size() < 3 && ratingCount >= 20) {
            reasons.add(String.format(Locale.ROOT, "%.1f 分的稳定口碑，来自 %d 条评分", averageRating, ratingCount));
        }

        var recommendation = new RecommendationDto(
                record.get("movieId").asLong(),
                record.get("title").asString(),
                record.get("released").isNull() ? null : record.get("released").asInt(),
                record.get("averageRating").isNull() ? null : averageRating,
                ratingCount,
                record.get("votes").asLong(),
                Math.max(0, Math.min(1, record.get("score").asDouble())),
                "TWO_STAGE_HYBRID_GRAPH",
                genres,
                reasons.stream().limit(3).toList()
        );
        return new RankedCandidate(
                recommendation,
                Set.copyOf(genres),
                Set.copyOf(tags),
                Set.copyOf(personIds)
        );
    }

    private List<RecommendationDto> diversify(List<RankedCandidate> candidates, int limit) {
        List<RankedCandidate> remaining = new ArrayList<>(candidates);
        List<RankedCandidate> selected = new ArrayList<>();
        double lambda = properties.diversityLambda();

        while (!remaining.isEmpty() && selected.size() < limit) {
            RankedCandidate best = null;
            double bestMmr = Double.NEGATIVE_INFINITY;
            for (RankedCandidate candidate : remaining) {
                double maximumSimilarity = selected.stream()
                        .mapToDouble(chosen -> featureSimilarity(candidate, chosen))
                        .max()
                        .orElse(0);
                double mmr = lambda * candidate.recommendation().score()
                        - (1.0 - lambda) * maximumSimilarity;
                if (best == null || mmr > bestMmr
                        || (Double.compare(mmr, bestMmr) == 0
                        && candidate.recommendation().score() > best.recommendation().score())) {
                    best = candidate;
                    bestMmr = mmr;
                }
            }
            selected.add(best);
            remaining.remove(best);
        }
        return selected.stream().map(RankedCandidate::recommendation).toList();
    }

    private double featureSimilarity(RankedCandidate left, RankedCandidate right) {
        return 0.45 * jaccard(left.genres(), right.genres())
                + 0.20 * jaccard(left.tags(), right.tags())
                + 0.35 * jaccard(left.people(), right.people());
    }

    private static double jaccard(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0;
        }
        Set<String> intersection = new HashSet<>(left);
        intersection.retainAll(right);
        Set<String> union = new HashSet<>(left);
        union.addAll(right);
        return intersection.size() / (double) union.size();
    }

    private static RankingMetrics evaluateRanking(List<RecommendationDto> recommendations,
                                                  Set<Long> relevantMovies,
                                                  int cutoff) {
        int hits = 0;
        double dcg = 0;
        for (int index = 0; index < recommendations.size(); index++) {
            if (relevantMovies.contains(recommendations.get(index).movieId())) {
                hits++;
                dcg += 1.0 / log2(index + 2.0);
            }
        }
        double idealDcg = 0;
        for (int index = 0; index < Math.min(cutoff, relevantMovies.size()); index++) {
            idealDcg += 1.0 / log2(index + 2.0);
        }
        return new RankingMetrics(
                hits / (double) relevantMovies.size(),
                hits > 0 ? 1.0 : 0.0,
                idealDcg == 0 ? 0 : dcg / idealDcg
        );
    }

    private static double intraListDiversity(List<RecommendationDto> recommendations) {
        if (recommendations.size() < 2) {
            return 0;
        }
        double total = 0;
        int pairs = 0;
        for (int left = 0; left < recommendations.size(); left++) {
            for (int right = left + 1; right < recommendations.size(); right++) {
                total += 1.0 - jaccard(
                        Set.copyOf(recommendations.get(left).genres()),
                        Set.copyOf(recommendations.get(right).genres())
                );
                pairs++;
            }
        }
        return pairs == 0 ? 0 : total / pairs;
    }

    private double roleWeight(String role) {
        return switch (role) {
            case "DIRECTED" -> properties.directorRoleWeight();
            case "WROTE" -> properties.writerRoleWeight();
            default -> properties.actorRoleWeight();
        };
    }

    private static String roleLabel(String role) {
        return switch (role) {
            case "DIRECTED" -> "导演";
            case "WROTE" -> "编剧";
            default -> "演员";
        };
    }

    private static List<String> strings(Value value) {
        if (value.isNull()) {
            return List.of();
        }
        return value.asList(item -> item.isNull() ? null : item.asString()).stream()
                .filter(item -> item != null && !item.isBlank())
                .distinct()
                .toList();
    }

    private static List<PersonMatch> personMatches(Value value) {
        if (value.isNull()) {
            return List.of();
        }
        return value.asList(person -> new PersonMatch(
                person.get("name").asString(),
                person.get("role").asString()
        ));
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2.0);
    }

    private static String evaluationProtocol(int sampleSize) {
        return "最近高分多目标留出法；混合图推荐与热门基线同场比较；至少 20 条评分；"
                + "每人留出最近最多 5 部高分电影；报告准确性、覆盖率和列表内多样性；最多评估 "
                + sampleSize + " 位活跃用户";
    }

    private Session sessionFor(String database) {
        return database == null ? driver.session() : driver.session(SessionConfig.forDatabase(database));
    }

    private String database() {
        return databaseSelectionProvider.getDatabaseSelection().getValue();
    }

    private record HeldOutRatings(long userId, List<Long> movieIds) {
    }

    private record PersonMatch(String name, String role) {
    }

    private record RankedCandidate(RecommendationDto recommendation,
                                   Set<String> genres,
                                   Set<String> tags,
                                   Set<String> people) {
    }

    private record RankingMetrics(double recall, double hitRate, double ndcg) {
    }

    private record EvaluationCache(int sampleSize, int cutoff, long createdAt, EvaluationMetricsDto metrics) {
    }
}
