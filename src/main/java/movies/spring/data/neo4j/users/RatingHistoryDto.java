package movies.spring.data.neo4j.users;

public record RatingHistoryDto(long movieId, String title, Integer released, Double averageRating,
								 double score, long timestamp) {
}
