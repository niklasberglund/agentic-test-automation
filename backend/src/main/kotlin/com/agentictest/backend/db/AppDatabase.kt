package com.agentictest.backend.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.sql.Database
import javax.sql.DataSource

/**
 * Owns the datasource, runs Flyway migrations, and exposes an Exposed [Database].
 * SQLite is single-writer, so the pool is capped at one connection for M1.
 */
class AppDatabase(jdbcUrl: String) {
    val dataSource: DataSource
    val database: Database

    init {
        val config = HikariConfig().apply {
            this.jdbcUrl = jdbcUrl
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        dataSource = HikariDataSource(config)
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate()
        database = Database.connect(dataSource)
    }

    companion object {
        fun sqliteFile(path: String) = AppDatabase("jdbc:sqlite:$path")
    }
}
