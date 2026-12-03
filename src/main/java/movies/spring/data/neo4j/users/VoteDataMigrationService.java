package movies.spring.data.neo4j.users;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.stereotype.Service;

@Service
public class VoteDataMigrationService {

	private final Driver driver;

	private final DatabaseSelectionProvider databaseSelectionProvider;

	public VoteDataMigrationService(Driver driver, DatabaseSelectionProvider databaseSelectionProvider) {
		this.driver = driver;
		this.databaseSelectionProvider = databaseSelectionProvider;
	}

	/**
	 * Converts the old scalar vote counter into graph relationships without losing its value.
	 * Historical votes cannot be attributed to real users, so each missing relationship gets a
	 * dedicated {@code LegacyVoter} source node. The migration is idempotent.
	 */
	public VoteMigrationSummary migrateAndSynchronize() {
		try (Session session = sessionFor(database())) {
			session.executeWrite(tx -> {
				tx.run("""
					CREATE CONSTRAINT legacy_vote_id_unique IF NOT EXISTS
					FOR (legacy:LegacyVoter) REQUIRE legacy.voteId IS UNIQUE
					""").consume();
				return null;
			});

			return session.executeWrite(tx -> {
				long duplicateVotesRemoved = tx.run("""
					MATCH (voter)-[vote:VOTED]->(movie:Movie)
					WITH voter, movie, collect(vote) AS relationships
					WHERE size(relationships) > 1
					WITH head(relationships) AS kept,
					     tail(relationships) AS duplicates,
					     reduce(latest = 0, current IN relationships |
					         CASE WHEN coalesce(current.timestamp, 0) > latest
					              THEN current.timestamp ELSE latest END) AS latestTimestamp
					SET kept.timestamp = latestTimestamp
					FOREACH (duplicate IN duplicates | DELETE duplicate)
					RETURN coalesce(sum(size(duplicates)), 0) AS removed
					""").single().get("removed").asLong();

				long legacyVotesCreated = tx.run("""
					MATCH (movie:Movie)
					WHERE movie.movieId IS NOT NULL
					OPTIONAL MATCH ()-[vote:VOTED]->(movie)
					WITH movie,
					     count(vote) AS relationshipVotes,
					     toInteger(coalesce(movie.votes, 0)) AS storedVotes
					WITH movie,
					     CASE WHEN storedVotes > relationshipVotes
					          THEN storedVotes - relationshipVotes ELSE 0 END AS missingVotes
					UNWIND CASE WHEN missingVotes > 0 THEN range(1, missingVotes) ELSE [] END AS ignored
					CREATE (legacy:LegacyVoter {voteId: randomUUID()})
					CREATE (legacy)-[:VOTED {timestamp: 0, legacy: true}]->(movie)
					RETURN count(*) AS created
					""").single().get("created").asLong();

				var synchronizedVotes = tx.run("""
					MATCH (movie:Movie)
					WHERE movie.movieId IS NOT NULL
					OPTIONAL MATCH ()-[vote:VOTED]->(movie)
					WITH movie, count(vote) AS voteCount
					SET movie.votes = voteCount
					RETURN count(movie) AS movies, coalesce(sum(voteCount), 0) AS votes
					""").single();

				return new VoteMigrationSummary(
						duplicateVotesRemoved,
						legacyVotesCreated,
						synchronizedVotes.get("movies").asLong(),
						synchronizedVotes.get("votes").asLong()
				);
			});
		}
	}

	private Session sessionFor(String database) {
		return database == null ? driver.session() : driver.session(SessionConfig.forDatabase(database));
	}

	private String database() {
		return databaseSelectionProvider.getDatabaseSelection().getValue();
	}
}
