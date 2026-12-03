package movies.spring.data.neo4j.importer;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "app.movielens.importer")
public record MovieLensImportProperties(boolean enabled, Path path, int batchSize) {

    public MovieLensImportProperties {
        if (batchSize <= 0) {
            batchSize = 1000;
        }
    }
}
