package movies.spring.data.neo4j.users;

public record VoteMigrationSummary(long duplicateVotesRemoved,
								   long legacyVotesCreated,
								   long moviesSynchronized,
								   long totalVotes) {
}
