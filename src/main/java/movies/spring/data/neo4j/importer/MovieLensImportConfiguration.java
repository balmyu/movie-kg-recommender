package movies.spring.data.neo4j.importer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

@Configuration
@EnableConfigurationProperties(MovieLensImportProperties.class)
class MovieLensImportConfiguration {

    private static final Logger log = LoggerFactory.getLogger(MovieLensImportConfiguration.class);

    @Bean
    @Order(10)
    @ConditionalOnProperty(name = "app.movielens.importer.enabled", havingValue = "true")
    ApplicationRunner movieLensImportRunner(MovieLensImportProperties properties,
                                             MovieLensImportService importService) {
        return args -> {
            log.info("Starting MovieLens import from {}", properties.path().toAbsolutePath());
            MovieLensImportSummary summary = importService.importDataset(properties.path(), properties.batchSize());
            log.info("MovieLens import finished: {}", summary);
        };
    }
}
