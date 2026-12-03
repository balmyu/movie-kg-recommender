package movies.spring.data.neo4j.importer;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "app.imdb.importer")
public record ImdbImportProperties(boolean enabled,
                                   Path path,
                                   Path movieLensPath,
                                   int batchSize,
                                   int maxCastPerMovie) {

    public ImdbImportProperties {
        if (path == null) {
            path = Path.of("./data/imdb");
        }
        if (movieLensPath == null) {
            movieLensPath = Path.of("./data/ml-latest-small");
        }
        if (batchSize <= 0) {
            batchSize = 2000;
        }
        if (maxCastPerMovie <= 0) {
            maxCastPerMovie = 10;
        }
    }
}
