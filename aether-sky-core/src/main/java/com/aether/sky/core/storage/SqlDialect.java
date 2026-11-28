package com.aether.sky.core.storage;

import com.aether.sky.core.config.CoreConfig;

public enum SqlDialect {
    SQLITE,
    MYSQL,
    MARIADB,
    POSTGRESQL;

    public static SqlDialect from(CoreConfig.DatabaseType type) {
        return switch (type) {
            case SQLITE -> SQLITE;
            case MYSQL -> MYSQL;
            case MARIADB -> MARIADB;
            case POSTGRESQL -> POSTGRESQL;
        };
    }

    public String blobType() {
        return switch (this) {
            case SQLITE, MYSQL, MARIADB -> "BLOB";
            case POSTGRESQL -> "BYTEA";
        };
    }

    public String textType() {
        return switch (this) {
            case SQLITE, POSTGRESQL -> "TEXT";
            case MYSQL, MARIADB -> "MEDIUMTEXT";
        };
    }

    public String uuidType() {
        return "VARCHAR(36)";
    }

    public String bigIntType() {
        return "BIGINT";
    }

    public String doubleType() {
        return switch (this) {
            case SQLITE -> "REAL";
            case MYSQL, MARIADB -> "DOUBLE";
            case POSTGRESQL -> "DOUBLE PRECISION";
        };
    }

    public String floatType() {
        return switch (this) {
            case SQLITE, POSTGRESQL -> "REAL";
            case MYSQL, MARIADB -> "FLOAT";
        };
    }
}
