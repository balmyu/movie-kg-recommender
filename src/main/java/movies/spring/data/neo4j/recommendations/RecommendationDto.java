package movies.spring.data.neo4j.recommendations;

import java.util.List;

public record RecommendationDto(long movieId,
								String title,
								Integer released,
								Double averageRating,
								long ratingCount,
								long votes,
								double score,
								String strategy,
								List<String> genres,
								List<String> reasons) {
}
