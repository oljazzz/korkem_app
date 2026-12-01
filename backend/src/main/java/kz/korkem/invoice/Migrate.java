package kz.korkem.invoice;

import org.flywaydb.core.Flyway;

/**
 * "java -jar app.jar migrate": brings the database up to date and exits, without starting the server.
 * Lets a deployment migrate as the tables' owner and then serve as a role that cannot change them.
 * Reads the same DB_URL, DB_USER and DB_PASSWORD as the server.
 */
final class Migrate {

    private Migrate() {}

    static void run() {
        var result = Flyway.configure().dataSource(env("DB_URL"), env("DB_USER"), env("DB_PASSWORD"))
                .locations("classpath:db/migration").load().migrate();
        // Finding none at all means they were not packaged, not that there is nothing to do
        if (result.targetSchemaVersion == null && result.initialSchemaVersion == null) {
            throw new IllegalStateException("No migrations found");
        }
        System.out.println("Migrations applied: " + result.migrationsExecuted + ", schema version: "
                + (result.targetSchemaVersion != null ? result.targetSchemaVersion : result.initialSchemaVersion));
    }

    private static String env(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is not set");
        return value;
    }
}
