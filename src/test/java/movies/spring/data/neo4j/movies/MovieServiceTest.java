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

import movies.spring.data.neo4j.importer.ImdbImportService;
import movies.spring.data.neo4j.users.UserService;
import movies.spring.data.neo4j.users.VoteDataMigrationService;
import movies.spring.data.neo4j.recommendations.RecommendationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class MovieServiceTest {

    private static final String PASSWORD = "foobar1234";

    @TempDir
    Path tempDirectory;

    @Container
    @ServiceConnection
    private static final Neo4jContainer<?> neo4jContainer = new Neo4jContainer<>("neo4j:" + env("NEO4J_VERSION", "5"))
            .withAdminPassword(PASSWORD);

    @DynamicPropertySource
    static void neo4jProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.neo4j.database", () -> "neo4j");
    }

    @BeforeEach
    void setup(@Autowired Driver driver) {
        try (Session session = driver.session()) {
            session.executeWrite(tx -> {
                tx.run("MATCH (n) DETACH DELETE n");
                tx.run("""
                    CREATE (TheMatrix:Movie {movieId:1, title:'The Matrix', released:1999, tagline:'Welcome to the Real World', averageRating:5.0, ratingCount:1})
                    CREATE (TheMatrixReloaded:Movie {movieId:2, title:'The Matrix Reloaded', released:2003, tagline:'Free your mind', averageRating:4.0, ratingCount:8})
                    CREATE (TheMatrixRevolutions:Movie {movieId:3, title:'The Matrix Revolutions', released:2003, tagline:'Everything that has a beginning has an end', averageRating:3.5, ratingCount:4})
                    CREATE (p:Person {name: 'Keanu Reeves', born: 1964}) -[:ACTED_IN {roles: ['Neo']}]-> (TheMatrix)
                    CREATE (sciFi:Genre {name: 'Sci-Fi'})
                    CREATE (TheMatrix)-[:IN_GENRE]->(sciFi)
                    CREATE (TheMatrixReloaded)-[:IN_GENRE]->(sciFi)
                    CREATE (TheMatrixRevolutions)-[:IN_GENRE]->(sciFi)
                    CREATE (TheMatrix)-[:HAS_TAG]->(:Tag {name: 'mind-bending'})
                    CREATE (:User {userId: 1})-[:RATED {score: 5.0, timestamp: 1}]->(TheMatrix)
                    CREATE (:User {userId: 2})-[:RATED {score: 3.0, timestamp: 2}]->(TheMatrix)
                    CREATE (:User {userId: 3})
                    """);
                return null;
            });
        }
    }

    @Test
    public void searches_movies_by_title(@Autowired MovieService service) {
        String title = "Matrix Re";
        assertThat(service.searchMoviesByTitle(title))
                .hasSize(2)
                .extracting(mr -> mr.movie().getTitle()).containsExactlyInAnyOrder("The Matrix Reloaded", "The Matrix Revolutions");
    }

    @Test
    public void fetches_movie_details(@Autowired MovieService service) {
        MovieDetailsDto details = service.fetchDetailsByTitle("The Matrix");

        assertThat(details.title()).isEqualTo("The Matrix");
        assertThat(details.cast()).containsExactly(new CastMemberDto("Keanu Reeves", "acted", "Neo"));
    }

    @Test
    public void fetches_movie_knowledge_graph(@Autowired MovieService service) {
        MovieGraphDto graph = service.fetchMovieGraph(1);

        assertThat(graph.nodes())
                .extracting(GraphNodeDto::id)
                .containsExactlyInAnyOrder("movie:1", "genre:Sci-Fi", "tag:mind-bending", "rating:1");
        assertThat(graph.links())
                .extracting(GraphLinkDto::type)
                .containsExactlyInAnyOrder("IN_GENRE", "HAS_TAG", "HAS_RATING");
    }

    @Test
    public void expands_genre_node_with_related_movies(@Autowired MovieService service) {
        MovieGraphDto graph = service.expandGraphNode("genre", "Sci-Fi", 2);

		assertThat(graph.nodes())
				.extracting(GraphNodeDto::id)
				.containsExactlyInAnyOrder("genre:Sci-Fi", "movie:2", "movie:3");
		assertThat(graph.links())
				.hasSize(2)
				.allMatch(link -> link.type().equals("IN_GENRE"));
    }

    @Test
    public void expands_rating_node_with_high_rating_users(@Autowired MovieService service) {
        MovieGraphDto graph = service.expandGraphNode("rating", "1", 8);

		assertThat(graph.nodes())
				.extracting(GraphNodeDto::id)
				.containsExactly("user:1");
		assertThat(graph.links())
				.extracting(GraphLinkDto::label)
				.containsExactly("5.0 分");
    }

    @Test
    public void records_one_vote_per_user_and_movie(@Autowired UserService userService) {
        var firstVote = userService.vote(1, 1);
        var repeatedVote = userService.vote(1, 1);
        var profile = userService.fetchProfile(1);

        assertThat(firstVote.created()).isTrue();
        assertThat(repeatedVote.created()).isFalse();
        assertThat(profile.voteCount()).isEqualTo(1);
        assertThat(profile.votes()).extracting(vote -> vote.movieId()).containsExactly(1L);
    }

    @Test
    public void migrates_old_vote_counts_and_keeps_the_counter_in_sync(@Autowired Driver driver,
                                                                        @Autowired UserService userService,
                                                                        @Autowired VoteDataMigrationService migrationService) {
        try (Session session = driver.session()) {
            session.executeWrite(tx -> {
                tx.run("""
                    MATCH (movie:Movie {movieId: 1})
                    CREATE (voter:User {userId: 10})-[:VOTED {timestamp: 100}]->(movie)
                    CREATE (voter)-[:VOTED {timestamp: 200}]->(movie)
                    SET movie.votes = 4
                    """);
                return null;
            });
        }

        var firstMigration = migrationService.migrateAndSynchronize();
        var secondMigration = migrationService.migrateAndSynchronize();
        var vote = userService.vote(1, 1);
        var repeatedVote = userService.vote(1, 1);

        assertThat(firstMigration.duplicateVotesRemoved()).isEqualTo(1);
        assertThat(firstMigration.legacyVotesCreated()).isEqualTo(3);
        assertThat(firstMigration.totalVotes()).isEqualTo(4);
        assertThat(secondMigration.duplicateVotesRemoved()).isZero();
        assertThat(secondMigration.legacyVotesCreated()).isZero();
        assertThat(secondMigration.totalVotes()).isEqualTo(4);
        assertThat(vote.movieVotes()).isEqualTo(5);
        assertThat(repeatedVote.movieVotes()).isEqualTo(5);

        try (Session session = driver.session()) {
            var record = session.executeRead(tx -> tx.run("""
                MATCH (movie:Movie {movieId: 1})
                OPTIONAL MATCH ()-[vote:VOTED]->(movie)
                RETURN movie.votes AS storedVotes,
                       count(vote) AS relationshipVotes,
                       count(CASE WHEN vote.legacy = true THEN 1 END) AS legacyVotes
                """).single());
            assertThat(record.get("storedVotes").asLong()).isEqualTo(5);
            assertThat(record.get("relationshipVotes").asLong()).isEqualTo(5);
            assertThat(record.get("legacyVotes").asLong()).isEqualTo(3);
        }
    }

    @Test
    public void creates_and_updates_a_user_rating(@Autowired UserService userService) {
        var created = userService.rate(3, 1, 4.5);
        var updated = userService.rate(3, 1, 5.0);
        var status = userService.fetchRatingStatus(3, 1);

        assertThat(created.created()).isTrue();
        assertThat(updated.created()).isFalse();
        assertThat(updated.previousScore()).isEqualTo(4.5);
        assertThat(updated.ratingCount()).isEqualTo(3);
        assertThat(updated.averageRating()).isCloseTo(13.0 / 3.0, within(0.0001));
        assertThat(status.rated()).isTrue();
        assertThat(status.score()).isEqualTo(5.0);
    }

    @Test
    public void recommends_unseen_movies_with_explanations(@Autowired RecommendationService recommendationService) {
        var recommendations = recommendationService.recommend(1, 2);

        assertThat(recommendations)
                .hasSize(2)
                .extracting(recommendation -> recommendation.movieId())
                .containsExactlyInAnyOrder(2L, 3L);
        assertThat(recommendations)
                .allSatisfy(recommendation -> {
                    assertThat(recommendation.strategy()).isEqualTo("TWO_STAGE_HYBRID_GRAPH");
                    assertThat(recommendation.reasons()).isNotEmpty();
                    assertThat(recommendation.reasons().get(0)).contains("Sci-Fi");
                });
    }

    @Test
    void imports_imdb_people_and_credits_in_bulk(@Autowired ImdbImportService importService,
                                                  @Autowired Driver driver) throws IOException {
        Path movieLensDirectory = Files.createDirectories(tempDirectory.resolve("movielens"));
        Path imdbDirectory = Files.createDirectories(tempDirectory.resolve("imdb"));
        Files.writeString(
                movieLensDirectory.resolve("links.csv"),
                "movieId,imdbId,tmdbId\n1,0000001,1\n",
                StandardCharsets.UTF_8
        );
        writeGzip(imdbDirectory.resolve("title.basics.tsv.gz"), """
                tconst\ttitleType\tprimaryTitle\toriginalTitle\tisAdult\tstartYear\tendYear\truntimeMinutes\tgenres
                tt0000001\tmovie\tThe Matrix\tThe Matrix\t0\t1999\t\\N\t136\tAction,Sci-Fi
                """);
        writeGzip(imdbDirectory.resolve("title.crew.tsv.gz"), """
                tconst\tdirectors\twriters
                tt0000001\tnm0000001,nm0000002\tnm0000003
                """);
        writeGzip(imdbDirectory.resolve("title.principals.tsv.gz"), """
                tconst\tordering\tnconst\tcategory\tjob\tcharacters
                tt0000001\t1\tnm0000004\tactor\t\\N\t["Hero"]
                tt0000001\t2\tnm0000005\tactress\t\\N\t["Trinity"]
                tt0000001\t3\tnm0000006\tactor\t\\N\t["Extra"]
                """);
        writeGzip(imdbDirectory.resolve("name.basics.tsv.gz"), """
                nconst\tprimaryName\tbirthYear\tdeathYear\tprimaryProfession\tknownForTitles
                nm0000001\tDirector One\t1960\t\\N\tdirector\ttt0000001
                nm0000002\tDirector Two\t1961\t\\N\tdirector\ttt0000001
                nm0000003\tWriter One\t1962\t\\N\twriter\ttt0000001
                nm0000004\tActor One\t1963\t\\N\tactor\ttt0000001
                nm0000005\tActor Two\t1964\t\\N\tactress\ttt0000001
                nm0000006\tIgnored Extra\t1965\t\\N\tactor\ttt0000001
                """);

        var summary = importService.importDataset(imdbDirectory, movieLensDirectory, 2, 2);

        assertThat(summary.linkedMovies()).isEqualTo(1);
        assertThat(summary.matchedMovies()).isEqualTo(1);
        assertThat(summary.people()).isEqualTo(5);
        assertThat(summary.directors()).isEqualTo(2);
        assertThat(summary.writers()).isEqualTo(1);
        assertThat(summary.actors()).isEqualTo(2);
        assertThat(summary.unmatchedMovies()).isZero();

        try (Session session = driver.session()) {
            var record = session.executeRead(tx -> tx.run("""
                    MATCH (person:Person)-[credit]->(movie:Movie {movieId: 1})
                    WHERE credit.source = 'IMDb'
                    RETURN count(DISTINCT person) AS people,
                           count(CASE WHEN type(credit) = 'DIRECTED' THEN 1 END) AS directors,
                           count(CASE WHEN type(credit) = 'WROTE' THEN 1 END) AS writers,
                           count(CASE WHEN type(credit) = 'ACTED_IN' THEN 1 END) AS actors,
                           collect(CASE WHEN credit.character IS NOT NULL THEN credit.character END) AS characters,
                           movie.runtimeMinutes AS runtime
                    """).single());
            assertThat(record.get("people").asLong()).isEqualTo(5);
            assertThat(record.get("directors").asLong()).isEqualTo(2);
            assertThat(record.get("writers").asLong()).isEqualTo(1);
            assertThat(record.get("actors").asLong()).isEqualTo(2);
            assertThat(record.get("characters").asList(value -> value.asString()))
                    .containsExactlyInAnyOrder("Hero", "Trinity");
            assertThat(record.get("runtime").asInt()).isEqualTo(136);
        }
    }

    private static void writeGzip(Path file, String contents) throws IOException {
        try (var output = new GZIPOutputStream(Files.newOutputStream(file));
             var writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
            writer.write(contents.stripIndent());
        }
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        if (value == null) {
            return defaultValue;
        }
        return value;
    }
}
