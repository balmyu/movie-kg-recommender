package movies.spring.data.neo4j.users;

public record RatingStatusDto(boolean rated, Double score, Long timestamp) {
}
