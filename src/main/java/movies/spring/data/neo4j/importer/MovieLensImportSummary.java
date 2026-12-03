package movies.spring.data.neo4j.importer;

public record MovieLensImportSummary(long movies, long ratings, long tags, long links) {
}
