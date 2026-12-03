package movies.spring.data.neo4j.importer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

@Service
public class ImdbImportService {

    private final Neo4jClient neo4jClient;

    private final ObjectMapper objectMapper;

    public ImdbImportService(Neo4jClient neo4jClient, ObjectMapper objectMapper) {
        this.neo4jClient = neo4jClient;
        this.objectMapper = objectMapper;
    }

    public ImdbImportSummary importDataset(Path imdbDirectory,
                                           Path movieLensDirectory,
                                           int requestedBatchSize,
                                           int requestedMaxCastPerMovie) throws IOException {
        int batchSize = Math.max(1, requestedBatchSize);
        int maxCastPerMovie = Math.max(1, requestedMaxCastPerMovie);
        Path linksFile = requiredFile(movieLensDirectory, "links.csv");
        Path basicsFile = requiredFile(imdbDirectory, "title.basics.tsv.gz");
        Path crewFile = requiredFile(imdbDirectory, "title.crew.tsv.gz");
        Path principalsFile = requiredFile(imdbDirectory, "title.principals.tsv.gz");
        Path namesFile = requiredFile(imdbDirectory, "name.basics.tsv.gz");

        Map<String, Long> movieIdsByImdbTitle = readMovieLinks(linksFile);
        createSchema();

        Set<String> matchedTitles = new HashSet<>();
        long matchedMovies = importMovieMetadata(basicsFile, movieIdsByImdbTitle, matchedTitles, batchSize);

        Set<String> requiredPeople = new HashSet<>();
        RelationCounts crewCounts = importCrew(crewFile, movieIdsByImdbTitle, requiredPeople, batchSize);
        long actors = importActors(
                principalsFile,
                movieIdsByImdbTitle,
                requiredPeople,
                batchSize,
                maxCastPerMovie
        );
        long people = importPeople(namesFile, requiredPeople, batchSize);

        return new ImdbImportSummary(
                movieIdsByImdbTitle.size(),
                matchedMovies,
                people,
                crewCounts.directors(),
                crewCounts.writers(),
                actors,
                movieIdsByImdbTitle.size() - matchedTitles.size()
        );
    }

    private Map<String, Long> readMovieLinks(Path linksFile) throws IOException {
        Map<String, Long> movieIdsByImdbTitle = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(linksFile, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return movieIdsByImdbTitle;
            }
            Map<String, Integer> header = headerIndexes(MovieLensCsvParser.parseLine(stripBom(headerLine)));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                List<String> values = MovieLensCsvParser.parseLine(line);
                String imdbTitleId = ImdbTsvParser.normalizeTitleId(csvValue(header, values, "imdbId"));
                if (imdbTitleId != null) {
                    movieIdsByImdbTitle.put(
                            imdbTitleId,
                            Long.parseLong(csvValue(header, values, "movieId"))
                    );
                }
            }
        }
        return movieIdsByImdbTitle;
    }

    private long importMovieMetadata(Path file,
                                     Map<String, Long> movieIdsByImdbTitle,
                                     Set<String> matchedTitles,
                                     int batchSize) throws IOException {
        return streamGzipTsv(file, batchSize, (header, values) -> {
            String titleId = tsvValue(header, values, "tconst");
            Long movieId = movieIdsByImdbTitle.get(titleId);
            if (movieId == null) {
                return null;
            }
            matchedTitles.add(titleId);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("movieId", movieId);
            row.put("imdbTitleId", titleId);
            row.put("imdbOriginalTitle", nullIfMissing(tsvValue(header, values, "originalTitle")));
            row.put("runtimeMinutes", ImdbTsvParser.nullableInteger(tsvValue(header, values, "runtimeMinutes")));
            return row;
        }, this::writeMovieMetadata);
    }

    private RelationCounts importCrew(Path file,
                                      Map<String, Long> movieIdsByImdbTitle,
                                      Set<String> requiredPeople,
                                      int batchSize) throws IOException {
        Counter directors = new Counter();
        Counter writers = new Counter();
        streamGzipTsv(file, batchSize, (header, values) -> {
            Long movieId = movieIdsByImdbTitle.get(tsvValue(header, values, "tconst"));
            if (movieId == null) {
                return null;
            }

            List<Map<String, Object>> relations = new ArrayList<>();
            addCrewRelations(
                    relations,
                    movieId,
                    ImdbTsvParser.commaSeparated(tsvValue(header, values, "directors")),
                    "DIRECTED",
                    directors,
                    requiredPeople
            );
            addCrewRelations(
                    relations,
                    movieId,
                    ImdbTsvParser.commaSeparated(tsvValue(header, values, "writers")),
                    "WROTE",
                    writers,
                    requiredPeople
            );
            return relations;
        }, this::writeCredits);
        return new RelationCounts(directors.value(), writers.value());
    }

    private long importActors(Path file,
                              Map<String, Long> movieIdsByImdbTitle,
                              Set<String> requiredPeople,
                              int batchSize,
                              int maxCastPerMovie) throws IOException {
        Map<Long, Integer> castCounts = new HashMap<>();
        return streamGzipTsv(file, batchSize, (header, values) -> {
            Long movieId = movieIdsByImdbTitle.get(tsvValue(header, values, "tconst"));
            if (movieId == null) {
                return null;
            }
            String category = tsvValue(header, values, "category");
            if (!"actor".equals(category) && !"actress".equals(category)) {
                return null;
            }
            int castCount = castCounts.getOrDefault(movieId, 0);
            if (castCount >= maxCastPerMovie) {
                return null;
            }

            String personId = tsvValue(header, values, "nconst");
            requiredPeople.add(personId);
            castCounts.put(movieId, castCount + 1);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("movieId", movieId);
            row.put("personId", personId);
            row.put("role", "ACTED_IN");
            row.put("creditOrder", ImdbTsvParser.nullableInteger(tsvValue(header, values, "ordering")));
            row.put("character", ImdbTsvParser.firstCharacter(
                    objectMapper,
                    tsvValue(header, values, "characters")
            ));
            return row;
        }, this::writeCredits);
    }

    private long importPeople(Path file, Set<String> requiredPeople, int batchSize) throws IOException {
        return streamGzipTsv(file, batchSize, (header, values) -> {
            String personId = tsvValue(header, values, "nconst");
            if (!requiredPeople.contains(personId)) {
                return null;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("personId", personId);
            row.put("name", tsvValue(header, values, "primaryName"));
            row.put("birthYear", ImdbTsvParser.nullableInteger(tsvValue(header, values, "birthYear")));
            row.put("deathYear", ImdbTsvParser.nullableInteger(tsvValue(header, values, "deathYear")));
            row.put("professions", ImdbTsvParser.commaSeparated(tsvValue(header, values, "primaryProfession")));
            return row;
        }, this::writePeople);
    }

    private long streamGzipTsv(Path file,
                               int batchSize,
                               TsvRowMapper mapper,
                               Consumer<List<Map<String, Object>>> writer) throws IOException {
        try (InputStream input = new GZIPInputStream(Files.newInputStream(file));
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return 0;
            }
            Map<String, Integer> header = headerIndexes(List.of(ImdbTsvParser.split(stripBom(headerLine))));
            List<Map<String, Object>> batch = new ArrayList<>(batchSize);
            long imported = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Object mapped = mapper.map(header, ImdbTsvParser.split(line));
                if (mapped instanceof Map<?, ?> row) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typedRow = (Map<String, Object>) row;
                    batch.add(typedRow);
                }
                else if (mapped instanceof List<?> rows) {
                    for (Object row : rows) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> typedRow = (Map<String, Object>) row;
                        batch.add(typedRow);
                    }
                }

                while (batch.size() >= batchSize) {
                    List<Map<String, Object>> current = List.copyOf(batch.subList(0, batchSize));
                    writer.accept(current);
                    imported += current.size();
                    batch.subList(0, batchSize).clear();
                }
            }
            if (!batch.isEmpty()) {
                writer.accept(List.copyOf(batch));
                imported += batch.size();
            }
            return imported;
        }
    }

    private void addCrewRelations(List<Map<String, Object>> relations,
                                  long movieId,
                                  List<String> personIds,
                                  String role,
                                  Counter counter,
                                  Set<String> requiredPeople) {
        for (String personId : personIds) {
            if (ImdbTsvParser.isMissing(personId)) {
                continue;
            }
            requiredPeople.add(personId);
            relations.add(Map.of(
                    "movieId", movieId,
                    "personId", personId,
                    "role", role
            ));
            counter.increment();
        }
    }

    private void createSchema() {
        neo4jClient.query(
                "CREATE CONSTRAINT person_imdb_id_unique IF NOT EXISTS FOR (person:Person) REQUIRE person.imdbId IS UNIQUE"
        ).run();
    }

    private void writeMovieMetadata(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MATCH (movie:Movie {movieId: row.movieId})
                SET movie.imdbTitleId = row.imdbTitleId,
                    movie.imdbOriginalTitle = row.imdbOriginalTitle,
                    movie.runtimeMinutes = row.runtimeMinutes,
                    movie.knowledgeSource = 'IMDb'
                """).bind(rows).to("rows").run();
    }

    private void writeCredits(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MATCH (movie:Movie {movieId: row.movieId})
                MERGE (person:Person {imdbId: row.personId})
                SET person.knowledgeSource = 'IMDb'
                FOREACH (_ IN CASE WHEN row.role = 'DIRECTED' THEN [1] ELSE [] END |
                    MERGE (person)-[credit:DIRECTED]->(movie)
                    SET credit.source = 'IMDb'
                )
                FOREACH (_ IN CASE WHEN row.role = 'WROTE' THEN [1] ELSE [] END |
                    MERGE (person)-[credit:WROTE]->(movie)
                    SET credit.source = 'IMDb'
                )
                FOREACH (_ IN CASE WHEN row.role = 'ACTED_IN' THEN [1] ELSE [] END |
                    MERGE (person)-[credit:ACTED_IN]->(movie)
                    SET credit.source = 'IMDb',
                        credit.character = row.character,
                        credit.creditOrder = row.creditOrder
                )
                """).bind(rows).to("rows").run();
    }

    private void writePeople(List<Map<String, Object>> rows) {
        neo4jClient.query("""
                UNWIND $rows AS row
                MERGE (person:Person {imdbId: row.personId})
                SET person.name = row.name,
                    person.birthYear = row.birthYear,
                    person.deathYear = row.deathYear,
                    person.primaryProfessions = row.professions,
                    person.knowledgeSource = 'IMDb'
                """).bind(rows).to("rows").run();
    }

    private static Path requiredFile(Path directory, String name) throws IOException {
        Path file = directory.resolve(name);
        if (!Files.isRegularFile(file)) {
            throw new IOException("Required import file does not exist: " + file.toAbsolutePath());
        }
        return file;
    }

    private static Map<String, Integer> headerIndexes(List<String> columns) {
        Map<String, Integer> indexes = new HashMap<>();
        for (int index = 0; index < columns.size(); index++) {
            indexes.put(columns.get(index), index);
        }
        return indexes;
    }

    private static String csvValue(Map<String, Integer> header, List<String> values, String column) {
        Integer index = header.get(column);
        if (index == null || index >= values.size()) {
            throw new IllegalArgumentException("Missing required CSV column: " + column);
        }
        return values.get(index);
    }

    private static String tsvValue(Map<String, Integer> header, String[] values, String column) {
        Integer index = header.get(column);
        if (index == null || index >= values.length) {
            throw new IllegalArgumentException("Missing required IMDb TSV column: " + column);
        }
        return values[index];
    }

    private static String nullIfMissing(String value) {
        return ImdbTsvParser.isMissing(value) ? null : value;
    }

    private static String stripBom(String value) {
        return value.startsWith("\uFEFF") ? value.substring(1) : value;
    }

    @FunctionalInterface
    private interface TsvRowMapper {
        Object map(Map<String, Integer> header, String[] values);
    }

    private record RelationCounts(long directors, long writers) {
    }

    private static final class Counter {
        private long value;

        void increment() {
            value++;
        }

        long value() {
            return value;
        }
    }
}
