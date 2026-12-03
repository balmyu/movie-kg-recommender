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
@EnableConfigurationProperties(ImdbImportProperties.class)
class ImdbImportConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ImdbImportConfiguration.class);

    @Bean
    @Order(20)
    @ConditionalOnProperty(name = "app.imdb.importer.enabled", havingValue = "true")
    ApplicationRunner imdbImportRunner(ImdbImportProperties properties, ImdbImportService importService) {
        return args -> {
            log.info("Starting IMDb enrichment from {}", properties.path().toAbsolutePath());
            ImdbImportSummary summary = importService.importDataset(
                    properties.path(),
                    properties.movieLensPath(),
                    properties.batchSize(),
                    properties.maxCastPerMovie()
            );
            log.info("IMDb enrichment finished: {}", summary);
        };
    }
}
