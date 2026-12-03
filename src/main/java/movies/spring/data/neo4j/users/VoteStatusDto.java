package movies.spring.data.neo4j.users;

public record VoteStatusDto(boolean voted, Long timestamp) {
}
