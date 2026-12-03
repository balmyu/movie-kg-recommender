package movies.spring.data.neo4j.users;

public record VoteResultDto(boolean created, long userId, long movieId, String title, long movieVotes,
							long timestamp) {
}
