package movies.spring.data.neo4j.users;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class VoteMigrationConfiguration {

	private static final Logger log = LoggerFactory.getLogger(VoteMigrationConfiguration.class);

	@Bean
	@ConditionalOnProperty(name = "app.votes.migration.enabled", havingValue = "true", matchIfMissing = true)
	ApplicationRunner voteMigrationRunner(VoteDataMigrationService migrationService) {
		return args -> {
			var summary = migrationService.migrateAndSynchronize();
			log.info("Vote data synchronized: {}", summary);
		};
	}
}
