package movies.spring.data.neo4j.users;

public record RatingResultDto(boolean created, long userId, long movieId, double score, Double previousScore,
								 double averageRating, long ratingCount, long timestamp) {
}
