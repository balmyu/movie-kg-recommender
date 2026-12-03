/*
 * Copyright (c) "Neo4j"
 * Neo4j Sweden AB [https://neo4j.com]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package movies.spring.data.neo4j.movies;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.neo4j.driver.types.TypeSystem;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * @author Michael Hunger
 * @author Mark Angrish
 * @author Jennifer Reif
 * @author Michael J. Simons
 */
@Service
public class MovieService {

	private final MovieRepository movieRepository;

	private final Neo4jClient neo4jClient;

	private final Driver driver;

	private final DatabaseSelectionProvider databaseSelectionProvider;

	MovieService(MovieRepository movieRepository,
				 Neo4jClient neo4jClient,
				 Driver driver,
				 DatabaseSelectionProvider databaseSelectionProvider) {

		this.movieRepository = movieRepository;
		this.neo4jClient = neo4jClient;
		this.driver = driver;
		this.databaseSelectionProvider = databaseSelectionProvider;
	}

	public MovieDetailsDto fetchDetailsByTitle(String title) {
		return this.neo4jClient
				.query("""
					MATCH (movie:Movie {title: $title})
					OPTIONAL MATCH (person:Person)-[r]->(movie)
					WITH movie, COLLECT({ name: person.name, job: REPLACE(TOLOWER(TYPE(r)), '_in', ''), role: HEAD(r.roles) }) as cast
					RETURN movie { .title, cast: cast }
					""")
				.in(database())
				.bindAll(Map.of("title", title))
				.fetchAs(MovieDetailsDto.class)
				.mappedBy(this::toMovieDetails)
				.one()
				.orElse(null);
	}

	public List<MovieResultDto> searchMoviesByTitle(String title) {
		return this.movieRepository.findSearchResults(title)
				.stream()
				.map(MovieResultDto::new)
				.toList();
	}

	public MovieGraphDto fetchMovieGraph(long movieId) {
		var nodes = new ArrayList<GraphNodeDto>();
		var links = new ArrayList<GraphLinkDto>();

		try (Session session = sessionFor(database())) {
			var records = session.executeRead(tx -> tx.run("""
				MATCH (movie:Movie {movieId: $movieId})
				CALL (movie) {
					OPTIONAL MATCH (movie)-[:IN_GENRE]->(genre:Genre)
					RETURN collect(DISTINCT genre.name) AS genres
				}
				CALL (movie) {
					OPTIONAL MATCH (movie)-[:HAS_TAG]->(tag:Tag)
					WITH tag ORDER BY tag.name
					RETURN collect(DISTINCT tag.name) AS tags
				}
				CALL (movie) {
					OPTIONAL MATCH (director:Person)-[:DIRECTED]->(movie)
					WHERE director.imdbId IS NOT NULL
					RETURN collect(DISTINCT director { .imdbId, .name, .birthYear }) AS directors
				}
				CALL (movie) {
					OPTIONAL MATCH (writer:Person)-[:WROTE]->(movie)
					WHERE writer.imdbId IS NOT NULL
					RETURN collect(DISTINCT writer { .imdbId, .name, .birthYear }) AS writers
				}
				CALL (movie) {
					OPTIONAL MATCH (actor:Person)-[credit:ACTED_IN]->(movie)
					WHERE actor.imdbId IS NOT NULL
					WITH actor, credit ORDER BY coalesce(credit.creditOrder, 9999), actor.name
					RETURN collect(actor { .imdbId, .name, .birthYear,
					       character: credit.character, creditOrder: credit.creditOrder })[0..8] AS actors
				}
				RETURN movie.title AS title,
				       movie.released AS released,
				       movie.averageRating AS averageRating,
				       movie.ratingCount AS ratingCount,
				       movie.votes AS votes,
				       genres, tags, directors, writers, actors
				""", Map.of("movieId", movieId)).list());

			if (records.isEmpty()) {
				return new MovieGraphDto(nodes, links);
			}

			var record = records.get(0);
			var movieNodeId = "movie:" + movieId;
			var released = record.get("released");
			var averageRating = record.get("averageRating");
			var movieDetail = movieDetail(released, averageRating, record.get("votes"));

			nodes.add(new GraphNodeDto(movieNodeId, "movie", record.get("title").asString(), movieDetail));

			record.get("genres").asList(Value::asString).forEach(genre -> {
				var nodeId = "genre:" + genre;
				nodes.add(new GraphNodeDto(nodeId, "genre", genre, "电影类型"));
				links.add(new GraphLinkDto(movieNodeId, nodeId, "IN_GENRE", "属于"));
			});

			record.get("tags").asList(Value::asString).forEach(tag -> {
				var nodeId = "tag:" + tag;
				nodes.add(new GraphNodeDto(nodeId, "tag", tag, "用户标签"));
				links.add(new GraphLinkDto(movieNodeId, nodeId, "HAS_TAG", "具有标签"));
			});

			Set<String> addedPeople = new HashSet<>();
			record.get("directors").values().forEach(person -> addPersonToGraph(
					nodes, links, addedPeople, movieNodeId, person, "DIRECTED", "导演", null
			));
			record.get("writers").values().forEach(person -> addPersonToGraph(
					nodes, links, addedPeople, movieNodeId, person, "WROTE", "编剧", null
			));
			record.get("actors").values().forEach(person -> {
				var character = person.get("character");
				addPersonToGraph(
						nodes, links, addedPeople, movieNodeId, person, "ACTED_IN",
						character.isNull() ? "出演" : "饰 " + character.asString(),
						character.isNull() ? null : character.asString()
				);
			});

			var ratingNodeId = "rating:" + movieId;
			var ratingCount = record.get("ratingCount").isNull() ? 0L : record.get("ratingCount").asLong();
			var ratingLabel = ratingCount == 0 || averageRating.isNull()
					? "暂无评分"
					: String.format(Locale.ROOT, "%.1f / 5", averageRating.asDouble());
			nodes.add(new GraphNodeDto(ratingNodeId, "rating", ratingLabel, ratingCount + " 条用户评分"));
			links.add(new GraphLinkDto(movieNodeId, ratingNodeId, "HAS_RATING", "平均评分"));
		}

		return new MovieGraphDto(nodes, links);
	}

	public MovieGraphDto expandGraphNode(String type, String value, int requestedLimit) {
		var nodes = new ArrayList<GraphNodeDto>();
		var links = new ArrayList<GraphLinkDto>();
		var limit = Math.max(1, Math.min(requestedLimit, 12));
		var normalizedType = type.toLowerCase(Locale.ROOT);

		if (normalizedType.equals("rating")) {
			return expandHighRatingUsers(value, limit);
		}
		if (normalizedType.equals("user")) {
			return expandUserFavorites(value, limit);
		}
		if (normalizedType.equals("person")) {
			return expandPerson(value, limit);
		}

		String query;
		String featureNodeId;
		String featureDetail;
		String relationshipType;
		String relationshipLabel;
		switch (normalizedType) {
			case "genre" -> {
				query = """
					MATCH (feature:Genre {name: $value})<-[:IN_GENRE]-(movie:Movie)
					RETURN movie.movieId AS movieId,
					       movie.title AS title,
					       movie.released AS released,
					       movie.averageRating AS averageRating,
					       movie.ratingCount AS ratingCount,
					       movie.votes AS votes
					ORDER BY coalesce(movie.ratingCount, 0) DESC,
					         coalesce(movie.averageRating, 0) DESC,
					         movie.title
					LIMIT $limit
					""";
				featureNodeId = "genre:" + value;
				featureDetail = "电影类型";
				relationshipType = "IN_GENRE";
				relationshipLabel = "属于";
			}
			case "tag" -> {
				query = """
					MATCH (feature:Tag {name: $value})<-[:HAS_TAG]-(movie:Movie)
					RETURN movie.movieId AS movieId,
					       movie.title AS title,
					       movie.released AS released,
					       movie.averageRating AS averageRating,
					       movie.ratingCount AS ratingCount,
					       movie.votes AS votes
					ORDER BY coalesce(movie.ratingCount, 0) DESC,
					         coalesce(movie.averageRating, 0) DESC,
					         movie.title
					LIMIT $limit
					""";
				featureNodeId = "tag:" + value;
				featureDetail = "用户标签";
				relationshipType = "HAS_TAG";
				relationshipLabel = "具有标签";
			}
			default -> {
				return new MovieGraphDto(nodes, links);
			}
		}

		nodes.add(new GraphNodeDto(featureNodeId, normalizedType, value, featureDetail));
		try (Session session = sessionFor(database())) {
			var records = session.executeRead(tx -> tx.run(query, Map.of("value", value, "limit", limit)).list());
			for (var record : records) {
				var movieId = record.get("movieId").asLong();
				var movieNodeId = "movie:" + movieId;
				nodes.add(new GraphNodeDto(
						movieNodeId,
						"movie",
						record.get("title").asString(),
						movieDetail(record.get("released"), record.get("averageRating"), record.get("votes"))
				));
				links.add(new GraphLinkDto(movieNodeId, featureNodeId, relationshipType, relationshipLabel));
			}
		}

		return new MovieGraphDto(nodes, links);
	}

	private MovieGraphDto expandPerson(String imdbId, int limit) {
		var nodes = new ArrayList<GraphNodeDto>();
		var links = new ArrayList<GraphLinkDto>();

		try (Session session = sessionFor(database())) {
			var records = session.executeRead(tx -> tx.run("""
				MATCH (person:Person {imdbId: $imdbId})-[credit:DIRECTED|WROTE|ACTED_IN]->(movie:Movie)
				RETURN person.name AS personName,
				       person.birthYear AS birthYear,
				       type(credit) AS creditType,
				       credit.character AS character,
				       movie.movieId AS movieId,
				       movie.title AS title,
				       movie.released AS released,
				       movie.averageRating AS averageRating,
				       movie.votes AS votes
				ORDER BY coalesce(movie.ratingCount, 0) DESC,
				         coalesce(movie.averageRating, 0) DESC,
				         movie.title
				LIMIT $limit
				""", Map.of("imdbId", imdbId, "limit", limit)).list());

			if (records.isEmpty()) {
				return new MovieGraphDto(nodes, links);
			}

			var first = records.get(0);
			var personNodeId = "person:" + imdbId;
			nodes.add(new GraphNodeDto(
					personNodeId,
					"person",
					first.get("personName").isNull() ? imdbId : first.get("personName").asString(),
					personDetail(first.get("birthYear"), null)
			));

			for (var record : records) {
				var movieId = record.get("movieId").asLong();
				var movieNodeId = "movie:" + movieId;
				var creditType = record.get("creditType").asString();
				var character = record.get("character");
				nodes.add(new GraphNodeDto(
						movieNodeId,
						"movie",
						record.get("title").asString(),
						movieDetail(record.get("released"), record.get("averageRating"), record.get("votes"))
				));
				links.add(new GraphLinkDto(
						personNodeId,
						movieNodeId,
						creditType,
						creditLabel(creditType, character)
				));
			}
		}

		return new MovieGraphDto(nodes, links);
	}

	private void addPersonToGraph(List<GraphNodeDto> nodes,
	                              List<GraphLinkDto> links,
	                              Set<String> addedPeople,
	                              String movieNodeId,
	                              Value person,
	                              String creditType,
	                              String creditLabel,
	                              String character) {
		var imdbId = person.get("imdbId").asString();
		var personNodeId = "person:" + imdbId;
		if (addedPeople.add(personNodeId)) {
			nodes.add(new GraphNodeDto(
					personNodeId,
					"person",
					person.get("name").isNull() ? imdbId : person.get("name").asString(),
					personDetail(person.get("birthYear"), character)
			));
		}
		links.add(new GraphLinkDto(personNodeId, movieNodeId, creditType, creditLabel));
	}

	private String personDetail(Value birthYear, String character) {
		var parts = new ArrayList<String>();
		if (!birthYear.isNull()) {
			parts.add("出生于 " + birthYear.asInt());
		}
		if (character != null && !character.isBlank()) {
			parts.add("角色：" + character);
		}
		return parts.isEmpty() ? "IMDb 影视人物" : String.join(" · ", parts);
	}

	private String creditLabel(String creditType, Value character) {
		return switch (creditType) {
			case "DIRECTED" -> "导演";
			case "WROTE" -> "编剧";
			case "ACTED_IN" -> character.isNull() ? "出演" : "饰 " + character.asString();
			default -> creditType;
		};
	}

	private MovieGraphDto expandHighRatingUsers(String movieIdValue, int limit) {
		var nodes = new ArrayList<GraphNodeDto>();
		var links = new ArrayList<GraphLinkDto>();
		long movieId;
		try {
			movieId = Long.parseLong(movieIdValue);
		}
		catch (NumberFormatException ignored) {
			return new MovieGraphDto(nodes, links);
		}

		try (Session session = sessionFor(database())) {
			var records = session.executeRead(tx -> tx.run("""
				MATCH (user:User)-[rating:RATED]->(movie:Movie {movieId: $movieId})
				WHERE rating.score >= 4.0
				RETURN user.userId AS userId,
				       movie.title AS movieTitle,
				       rating.score AS score,
				       rating.timestamp AS timestamp
				ORDER BY rating.score DESC, rating.timestamp DESC, user.userId
				LIMIT $limit
				""", Map.of("movieId", movieId, "limit", limit)).list());

			for (var record : records) {
				var userId = record.get("userId").asLong();
				var score = record.get("score").asDouble();
				var scoreLabel = String.format(Locale.ROOT, "%.1f 分", score);
				nodes.add(new GraphNodeDto(
						"user:" + userId,
						"user",
						"用户 " + userId,
						"给《" + record.get("movieTitle").asString() + "》评分 " + scoreLabel
				));
				links.add(new GraphLinkDto("user:" + userId, "movie:" + movieId, "RATED", scoreLabel));
			}
		}

		return new MovieGraphDto(nodes, links);
	}

	private MovieGraphDto expandUserFavorites(String userIdValue, int limit) {
		var nodes = new ArrayList<GraphNodeDto>();
		var links = new ArrayList<GraphLinkDto>();
		long userId;
		try {
			userId = Long.parseLong(userIdValue);
		}
		catch (NumberFormatException ignored) {
			return new MovieGraphDto(nodes, links);
		}

		nodes.add(new GraphNodeDto("user:" + userId, "user", "用户 " + userId, "点击可查看其高分电影"));
		try (Session session = sessionFor(database())) {
			var records = session.executeRead(tx -> tx.run("""
				MATCH (user:User {userId: $userId})-[rating:RATED]->(movie:Movie)
				WHERE rating.score >= 4.0
				RETURN movie.movieId AS movieId,
				       movie.title AS title,
				       movie.released AS released,
				       movie.averageRating AS averageRating,
				       movie.votes AS votes,
				       rating.score AS score,
				       rating.timestamp AS timestamp
				ORDER BY rating.score DESC, rating.timestamp DESC, movie.title
				LIMIT $limit
				""", Map.of("userId", userId, "limit", limit)).list());

			for (var record : records) {
				var movieId = record.get("movieId").asLong();
				var scoreLabel = String.format(Locale.ROOT, "%.1f 分", record.get("score").asDouble());
				nodes.add(new GraphNodeDto(
						"movie:" + movieId,
						"movie",
						record.get("title").asString(),
						movieDetail(record.get("released"), record.get("averageRating"), record.get("votes"))
				));
				links.add(new GraphLinkDto("user:" + userId, "movie:" + movieId, "RATED", scoreLabel));
			}
		}

		return new MovieGraphDto(nodes, links);
	}

	private String movieDetail(Value released, Value averageRating, Value votes) {
		return (released.isNull() ? "年份未知" : released.asInt())
				+ " · "
				+ (averageRating.isNull() ? "暂无评分" : String.format(Locale.ROOT, "%.1f 分", averageRating.asDouble()))
				+ " · "
				+ (votes.isNull() ? 0L : votes.asLong()) + " 票";
	}

	private Session sessionFor(String database) {
		if (database == null) {
			return driver.session();
		}
		return driver.session(SessionConfig.forDatabase(database));
	}

	private String database() {
		return databaseSelectionProvider.getDatabaseSelection().getValue();
	}

	private MovieDetailsDto toMovieDetails(TypeSystem ignored, org.neo4j.driver.Record record) {
		var movie = record.get("movie");
		return new MovieDetailsDto(
				movie.get("title").asString(),
				movie.get("cast").asList((member) -> {
					var result = new CastMemberDto(
							member.get("name").asString(),
							member.get("job").asString()
					);
					var role = member.get("role");
					if (role.isNull()) {
						return result;
					}
					return result.withRole(role.asString());
				})
		);
	}
}
