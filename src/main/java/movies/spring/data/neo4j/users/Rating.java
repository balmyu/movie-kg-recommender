package movies.spring.data.neo4j.users;

import movies.spring.data.neo4j.movies.Movie;
import org.springframework.data.neo4j.core.schema.RelationshipId;
import org.springframework.data.neo4j.core.schema.RelationshipProperties;
import org.springframework.data.neo4j.core.schema.TargetNode;

@RelationshipProperties
public class Rating {

    @RelationshipId
    private Long id;

    private final double score;

    private final long timestamp;

    @TargetNode
    private final Movie movie;

    public Rating(double score, long timestamp, Movie movie) {
        this.score = score;
        this.timestamp = timestamp;
        this.movie = movie;
    }

    public double getScore() {
        return score;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public Movie getMovie() {
        return movie;
    }
}
