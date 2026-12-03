package movies.spring.data.neo4j.users;

import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;
import org.springframework.data.neo4j.core.schema.Relationship;

import java.util.ArrayList;
import java.util.List;

@Node("User")
public class UserProfile {

    @Id
    private final Long userId;

    private String username;

    @Relationship(type = "RATED", direction = Relationship.Direction.OUTGOING)
    private List<Rating> ratings = new ArrayList<>();

    public UserProfile(Long userId, String username) {
        this.userId = userId;
        this.username = username;
    }

    public Long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public List<Rating> getRatings() {
        return ratings;
    }
}
