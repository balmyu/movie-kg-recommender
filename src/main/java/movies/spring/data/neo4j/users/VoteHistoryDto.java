package movies.spring.data.neo4j.users;

public record VoteHistoryDto(long movieId, String title, Integer released, Double averageRating, long timestamp) {
}
