package movies.spring.data.neo4j.importer;

public record ImdbImportSummary(long linkedMovies,
                                long matchedMovies,
                                long people,
                                long directors,
                                long writers,
                                long actors,
                                long unmatchedMovies) {
}
