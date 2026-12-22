package keel;

public record Caller(String name, Role role) {
    public enum Role { CUSTOMER, ANALYST, ADMIN, INVESTIGATOR }
}
