package movies.spring.data.neo4j.importer;

import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class MovieLensImportService {

    private static final Pattern RELEASE_YEAR = Pattern.compile("\\((\\d{4})\\)$");

    private final Neo4jClient neo4jClient;

    public MovieLensImportService(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    public MovieLensImportSummary importDataset(Path datasetDirectory, int batchSize) throws IOException {
        Path moviesFile = requiredFile(datasetDirectory, "movies.csv");
        Path ratingsFile = requiredFile(datasetDirectory, "ratings.csv");
        Path tagsFile = datasetDirectory.resolve("tags.csv");
        Path linksFile = datasetDirectory.resolve("links.csv");

        createSchema();

        long movies = importCsv(moviesFile, batchSize, this::mapMovie, this::writeMovies);
        long ratings = importCsv(ratingsFile, batchSize, this::mapRating, this::writeRatings);
        long tags = Files.isRegularFile(tagsFile)
                ? importCsv(tagsFile, batchSize, this::mapTag, this::writeTags)
                : 0;
        long links = Files.isRegularFile(linksFile)
                ? importCsv(linksFile, batchSize, this::mapLink, this::writeLinks)
                : 0;

        refreshMovieStatistics();
        return new MovieLensImportSummary(movies, ratings, tags, links);
    }

    private void createSchema() {
        List.of(
                "CREATE CONSTRAINT movie_id_unique IF NOT EXISTS FOR (movie:Movie) REQUIRE movie.movieId IS UNIQUE",
                "CREATE CONSTRAINT user_id_unique IF NOT EXISTS FOR (user:User) REQUIRE user.userId IS UNIQUE",
                "CREATE CONSTRAINT genre_name_unique IF NOT EXISTS FOR (genre:Genre) REQUIRE genre.name IS UNIQUE",
                "CREATE CONSTRAINT tag_name_unique IF NOT EXISTS FOR (tag:Tag) REQUIRE tag.name IS UNIQUE",
                "CREATE INDEX movie_title_index IF NOT EXISTS FOR (movie:Movie) ON (movie.title)"
        ).forEach(query -> neo4jClient.query(query).run());
    }

    private long importCsv(Path file,
                           int batchSize,
                           CsvRowMapper mapper,
                           Consumer<List<Map<String, Object>>> writer) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return 0;
            }

            Map<String, Integer> header = headerIndexes(headerLine);
            List<Map<String, Object>> batch = new ArrayList<>(batchSize);
            long imported = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                batch.add(mapper.map(header, MovieLensCsvParser.parseLine(line)));
                if (batch.size() >= batchSize) {
                    writer.accept(List.copyOf(batch));
                    imported += batch.size();
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                writer.accept(List.copyOf(batch));
                imported += batch.size();
            }
            return imported;
        }
    }

    private Map<String, Object> mapMovie(Map<String, Integer> header, List<String> values) {
        long movieId = Long.parseLong(value(header, values, "movieId"));
        String originalTitle = value(header, values, "title").trim();
        Matcher yearMatcher = RELEASE_YEAR.matcher(originalTitle);
        Integer released = null;
        String title = originalTitle;
        if (yearMatcher.find()) {
            released = Integer.valueOf(yearMatcher.group(1));
            title = originalTitle.substring(0, yearMatcher.start()).trim();
        }

        List<String> genres = Arrays.stream(value(header, values, "genres").split("\\|"))
                .map(String::trim)
                .filter(genre -> !genre.isBlank())
                .filter(genre -> !"(no genres listed)".equals(genre))
                .toList();

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("movieId", movieId);
        row.put("title", title);
        row.put("originalTitle", originalTitle);
        row.put("released", released);
        row.put("genres", genres);
        return row;
    }

    private Map<String, Object> mapRating(Map<String, Integer> header, List<String> values) {
        return Map.of(
                "userId", Long.parseLong(value(header, values, "userId")),
                "movieId", Long.parseLong(value(header, values, "movieId")),
                "score", Double.parseDouble(value(header, values, "rating")),
                "timestamp", Long.parseLong(value(header, values, "timestamp"))
        );
    }

    private Map<String, Object> mapTag(Map<String, Integer> header, List<String> values) {
        return Map.of(
                "userId", Long.parseLong(value(header, values, "userId")),
                "movieId", Long.parseLong(value(header, values, "movieId")),
                "name", value(header, values, "tag").trim().toLowerCase(),
                "timestamp", Long.parseLong(value(header, values, "timestamp"))
        );
    }

    private Map<String, Object> mapLink(Map<String, Integer> header, List<String> values) {
        Map<String, Object> row = new HashMap<>();
        row.put("movieId", Long.parseLong(value(header, values, "movieId")));
        row.put("imdbId", nullable(value(header, values, "imdbId")));
        row.put("tmdbId", nullable(value(header, values, "tmdbId")));
        return row;
    }

    private void writeMovies(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MERGE (movie:Movie {movieId: row.movieId})
                SET movie.title = row.title,
                    movie.originalTitle = row.originalTitle,
                    movie.released = row.released
                WITH movie, row
                UNWIND row.genres AS genreName
                MERGE (genre:Genre {name: genreName})
                MERGE (movie)-[:IN_GENRE]->(genre)
                """).bind(rows).to("rows").run();
    }

    private void writeRatings(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MERGE (user:User {userId: row.userId})
                WITH user, row
                MATCH (movie:Movie {movieId: row.movieId})
                MERGE (user)-[rating:RATED]->(movie)
                SET rating.score = row.score,
                    rating.timestamp = row.timestamp
                """).bind(rows).to("rows").run();
    }

    private void writeTags(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MERGE (user:User {userId: row.userId})
                MERGE (tag:Tag {name: row.name})
                WITH user, tag, row
                MATCH (movie:Movie {movieId: row.movieId})
                MERGE (user)-[:USED_TAG]->(tag)
                MERGE (movie)-[:HAS_TAG]->(tag)
                """).bind(rows).to("rows").run();
    }

    private void writeLinks(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MATCH (movie:Movie {movieId: row.movieId})
                SET movie.imdbId = row.imdbId,
                    movie.tmdbId = row.tmdbId
                """).bind(rows).to("rows").run();
    }

    private void refreshMovieStatistics() {
        neo4jClient.query("""
                MATCH (movie:Movie)
                WHERE movie.movieId IS NOT NULL
                OPTIONAL MATCH (movie)<-[rating:RATED]-(:User)
                WITH movie, count(rating) AS ratingCount, avg(rating.score) AS averageRating
                SET movie.ratingCount = ratingCount,
                    movie.averageRating = coalesce(averageRating, 0.0)
                """).run();
    }

    private static Path requiredFile(Path directory, String name) throws IOException {
        Path file = directory.resolve(name);
        if (!Files.isRegularFile(file)) {
            throw new IOException("Required MovieLens file does not exist: " + file.toAbsolutePath());
        }
        return file;
    }

    private static Map<String, Integer> headerIndexes(String line) {
        List<String> columns = MovieLensCsvParser.parseLine(stripBom(line));
        Map<String, Integer> indexes = new HashMap<>();
        for (int index = 0; index < columns.size(); index++) {
            indexes.put(columns.get(index), index);
        }
        return indexes;
    }

    private static String value(Map<String, Integer> header, List<String> values, String column) {
        Integer index = header.get(column);
        if (index == null || index >= values.size()) {
            throw new IllegalArgumentException("Missing required CSV column: " + column);
        }
        return values.get(index);
    }

    private static String nullable(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String stripBom(String value) {
        return value.startsWith("\uFEFF") ? value.substring(1) : value;
    }

    @FunctionalInterface
    private interface CsvRowMapper {
        Map<String, Object> map(Map<String, Integer> header, List<String> values);
    }
}
