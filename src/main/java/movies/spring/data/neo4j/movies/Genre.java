package movies.spring.data.neo4j.movies;

import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

@Node("Genre")
public class Genre {

    @Id
    private final String name;

    public Genre(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }
}
