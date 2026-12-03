package movies.spring.data.neo4j.recommendations;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.data.neo4j.core.Neo4jClient;

@Configuration
@EnableConfigurationProperties(RecommendationProperties.class)
class RecommendationConfiguration {

    @Bean
    @Order(30)
    ApplicationRunner recommendationGraphPreparation(Neo4jClient neo4jClient) {
        return args -> neo4jClient.query("""
                MATCH (person:Person)
                WHERE person.imdbId IS NOT NULL AND person.creditCount IS NULL
                CALL (person) {
                    OPTIONAL MATCH (person)-[credit:DIRECTED|WROTE|ACTED_IN]->(:Movie)
                    RETURN count(credit) AS creditCount
                }
                SET person.creditCount = creditCount
                """).run();
    }
}
