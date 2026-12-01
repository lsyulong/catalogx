package io.catalogx.core.identity;

public record Actor(String id, String displayName, boolean administrator) {
    public static Actor from(UserAccount user) {
        return new Actor(user.id(), user.displayName(), user.administrator());
    }
}
