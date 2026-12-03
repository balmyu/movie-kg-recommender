package movies.spring.data.neo4j.users;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class UserService {

	private final Driver driver;

	private final DatabaseSelectionProvider databaseSelectionProvider;

	public UserService(Driver driver, DatabaseSelectionProvider databaseSelectionProvider) {
		this.driver = driver;
		this.databaseSelectionProvider = databaseSelectionProvider;
	}

	public List<UserOptionDto> listUsers(int requestedLimit) {
		var limit = Math.max(1, Math.min(requestedLimit, 1000));
		try (Session session = sessionFor(database())) {
			return session.executeRead(tx -> tx.run("""
				MATCH (user:User)
				WHERE user.userId IS NOT NULL
				RETURN user.userId AS userId,
				       coalesce(user.username, '用户 ' + toString(user.userId)) AS username
				ORDER BY user.userId
				LIMIT $limit
				""", Map.of("limit", limit)).list(record -> new UserOptionDto(
					record.get("userId").asLong(),
					record.get("username").asString()
			)));
		}
	}

	public UserProfileDto fetchProfile(long userId) {
		try (Session session = sessionFor(database())) {
			var summary = session.executeRead(tx -> tx.run("""
				MATCH (user:User {userId: $userId})
				CALL (user) {
					OPTIONAL MATCH (user)-[rating:RATED]->(:Movie)
					RETURN count(rating) AS ratingCount,
					       coalesce(avg(rating.score), 0.0) AS averageScore,
					       count(CASE WHEN rating.score >= 4.0 THEN 1 END) AS highRatingCount
				}
				CALL (user) {
					OPTIONAL MATCH (user)-[vote:VOTED]->(:Movie)
					RETURN count(vote) AS voteCount
				}
				RETURN coalesce(user.username, '用户 ' + toString(user.userId)) AS username,
				       ratingCount, averageScore, highRatingCount, voteCount
				""", Map.of("userId", userId)).list());

			if (summary.isEmpty()) {
				return null;
			}

			var favoriteGenres = session.executeRead(tx -> tx.run("""
				MATCH (:User {userId: $userId})-[rating:RATED]->(movie:Movie)-[:IN_GENRE]->(genre:Genre)
				WHERE rating.score >= 4.0
				RETURN genre.name AS name, count(DISTINCT movie) AS movieCount
				ORDER BY movieCount DESC, name
				LIMIT 6
				""", Map.of("userId", userId)).list(record -> new FavoriteGenreDto(
					record.get("name").asString(),
					record.get("movieCount").asLong()
			)));

			var recentRatings = session.executeRead(tx -> tx.run("""
				MATCH (:User {userId: $userId})-[rating:RATED]->(movie:Movie)
				RETURN movie.movieId AS movieId, movie.title AS title, movie.released AS released,
				       movie.averageRating AS averageRating, rating.score AS score,
				       rating.timestamp AS timestamp
				ORDER BY rating.timestamp DESC
				LIMIT 10
				""", Map.of("userId", userId)).list(record -> new RatingHistoryDto(
					record.get("movieId").asLong(),
					record.get("title").asString(),
					record.get("released").isNull() ? null : record.get("released").asInt(),
					record.get("averageRating").isNull() ? null : record.get("averageRating").asDouble(),
					record.get("score").asDouble(),
					record.get("timestamp").isNull() ? 0L : record.get("timestamp").asLong()
			)));

			var votes = session.executeRead(tx -> tx.run("""
				MATCH (:User {userId: $userId})-[vote:VOTED]->(movie:Movie)
				RETURN movie.movieId AS movieId, movie.title AS title, movie.released AS released,
				       movie.averageRating AS averageRating, vote.timestamp AS timestamp
				ORDER BY vote.timestamp DESC
				LIMIT 50
				""", Map.of("userId", userId)).list(record -> new VoteHistoryDto(
					record.get("movieId").asLong(),
					record.get("title").asString(),
					record.get("released").isNull() ? null : record.get("released").asInt(),
					record.get("averageRating").isNull() ? null : record.get("averageRating").asDouble(),
					record.get("timestamp").isNull() ? 0L : record.get("timestamp").asLong()
			)));

			var record = summary.get(0);
			return new UserProfileDto(
					userId,
					record.get("username").asString(),
					record.get("ratingCount").asLong(),
					record.get("averageScore").asDouble(),
					record.get("highRatingCount").asLong(),
					record.get("voteCount").asLong(),
					favoriteGenres,
					recentRatings,
					votes
			);
		}
	}

	public VoteStatusDto fetchVoteStatus(long userId, long movieId) {
		try (Session session = sessionFor(database())) {
			return session.executeRead(tx -> tx.run("""
				MATCH (:User {userId: $userId}), (:Movie {movieId: $movieId})
				OPTIONAL MATCH (:User {userId: $userId})-[vote:VOTED]->(:Movie {movieId: $movieId})
				RETURN vote IS NOT NULL AS voted, vote.timestamp AS timestamp
				""", Map.of("userId", userId, "movieId", movieId)).list()).stream()
					.findFirst()
					.map(record -> new VoteStatusDto(
							record.get("voted").asBoolean(),
							record.get("timestamp").isNull() ? null : record.get("timestamp").asLong()
					))
					.orElse(null);
		}
	}

	public RatingStatusDto fetchRatingStatus(long userId, long movieId) {
		try (Session session = sessionFor(database())) {
			return session.executeRead(tx -> tx.run("""
				MATCH (:User {userId: $userId}), (:Movie {movieId: $movieId})
				OPTIONAL MATCH (:User {userId: $userId})-[rating:RATED]->(:Movie {movieId: $movieId})
				RETURN rating IS NOT NULL AS rated, rating.score AS score, rating.timestamp AS timestamp
				""", Map.of("userId", userId, "movieId", movieId)).list()).stream()
					.findFirst()
					.map(record -> new RatingStatusDto(
							record.get("rated").asBoolean(),
							record.get("score").isNull() ? null : record.get("score").asDouble(),
							record.get("timestamp").isNull() ? null : record.get("timestamp").asLong()
					))
					.orElse(null);
		}
	}

	public RatingResultDto rate(long userId, long movieId, double score) {
		if (score < 0.5 || score > 5.0 || Math.abs(score * 2 - Math.rint(score * 2)) > 0.000001) {
			throw new IllegalArgumentException("评分必须是 0.5 到 5.0 之间的半星分值");
		}

		try (Session session = sessionFor(database())) {
			return session.executeWrite(tx -> tx.run("""
				MATCH (user:User {userId: $userId}), (movie:Movie {movieId: $movieId})
				OPTIONAL MATCH (user)-[previous:RATED]->(movie)
				WITH user, movie, previous IS NULL AS created, previous.score AS previousScore
				MERGE (user)-[rating:RATED]->(movie)
				SET rating.score = $score, rating.timestamp = toInteger(timestamp() / 1000)
				WITH movie, rating, created, previousScore
				MATCH (movie)<-[allRating:RATED]-(:User)
				WITH movie, rating, created, previousScore,
				     count(allRating) AS ratingCount, avg(allRating.score) AS averageRating
				SET movie.ratingCount = ratingCount, movie.averageRating = averageRating
				RETURN created, previousScore, rating.score AS score, rating.timestamp AS timestamp,
				       averageRating, ratingCount
				""", Map.of("userId", userId, "movieId", movieId, "score", score)).list()).stream()
					.findFirst()
					.map(record -> new RatingResultDto(
							record.get("created").asBoolean(),
							userId,
							movieId,
							record.get("score").asDouble(),
							record.get("previousScore").isNull() ? null : record.get("previousScore").asDouble(),
							record.get("averageRating").asDouble(),
							record.get("ratingCount").asLong(),
							record.get("timestamp").asLong()
					))
					.orElse(null);
		}
	}

	public VoteResultDto vote(long userId, long movieId) {
		try (Session session = sessionFor(database())) {
			return session.executeWrite(tx -> tx.run("""
				MATCH (user:User {userId: $userId}), (movie:Movie {movieId: $movieId})
				OPTIONAL MATCH (user)-[existing:VOTED]->(movie)
				WITH user, movie, existing IS NOT NULL AS alreadyVoted
				MERGE (user)-[vote:VOTED]->(movie)
				ON CREATE SET vote.timestamp = timestamp()
				WITH movie, vote, alreadyVoted
				OPTIONAL MATCH ()-[allVote:VOTED]->(movie)
				WITH movie, vote, alreadyVoted, count(allVote) AS movieVotes
				SET movie.votes = movieVotes
				RETURN NOT alreadyVoted AS created, movie.title AS title, movieVotes,
				       vote.timestamp AS timestamp
				""", Map.of("userId", userId, "movieId", movieId)).list()).stream()
					.findFirst()
					.map(record -> new VoteResultDto(
							record.get("created").asBoolean(),
							userId,
							movieId,
							record.get("title").asString(),
							record.get("movieVotes").asLong(),
							record.get("timestamp").asLong()
					))
					.orElse(null);
		}
	}

	private Session sessionFor(String database) {
		return database == null ? driver.session() : driver.session(SessionConfig.forDatabase(database));
	}

	private String database() {
		return databaseSelectionProvider.getDatabaseSelection().getValue();
	}
}
