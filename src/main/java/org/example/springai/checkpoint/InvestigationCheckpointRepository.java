package org.example.springai.checkpoint;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class InvestigationCheckpointRepository {

    private final JdbcTemplate jdbcTemplate;

    public InvestigationCheckpointRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @PostConstruct
    public void initializeSchema() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS AGENT_CHECKPOINT (
                    investigation_id VARCHAR(36) PRIMARY KEY,
                    conversation_id VARCHAR(255) NOT NULL,
                    status VARCHAR(20) NOT NULL,
                    model_calls_used INTEGER NOT NULL
                        CHECK (model_calls_used >= 0),
                    messages_json CLOB NOT NULL
                )
                """);
    }

    /**
     * Inserts a new checkpoint or replaces the saved state
     * for the same investigation. MERGE here uses H2 syntax.
     */
    public void save(InvestigationCheckpoint checkpoint) {
        jdbcTemplate.update("""
                MERGE INTO AGENT_CHECKPOINT (
                    investigation_id,
                    conversation_id,
                    status,
                    model_calls_used,
                    messages_json
                )
                KEY (investigation_id)
                VALUES (?, ?, ?, ?, ?)
                """,
                checkpoint.investigationId(),
                checkpoint.conversationId(),
                checkpoint.status().name(),
                checkpoint.modelCallsUsed(),
                checkpoint.messagesJson()
        );
    }

    public Optional<InvestigationCheckpoint> findById(
            String investigationId) {

        List<InvestigationCheckpoint> checkpoints = jdbcTemplate.query("""
                SELECT investigation_id,
                       conversation_id,
                       status,
                       model_calls_used,
                       messages_json
                FROM AGENT_CHECKPOINT
                WHERE investigation_id = ?
                """,
                (rs, rowNum) -> new InvestigationCheckpoint(
                        rs.getString("investigation_id"),
                        rs.getString("conversation_id"),
                        InvestigationStatus.valueOf(
                                rs.getString("status")
                        ),
                        rs.getInt("model_calls_used"),
                        rs.getString("messages_json")
                ),
                investigationId
        );

        return checkpoints.stream().findFirst();
    }

    public Optional<InvestigationCheckpoint> findInProgress(
            String conversationId) {

        List<InvestigationCheckpoint> checkpoints = jdbcTemplate.query("""
            SELECT investigation_id,
                   conversation_id,
                   status,
                   model_calls_used,
                   messages_json
            FROM AGENT_CHECKPOINT
            WHERE conversation_id = ?
              AND status = ?
            """,
                (rs, rowNum) -> new InvestigationCheckpoint(
                        rs.getString("investigation_id"),
                        rs.getString("conversation_id"),
                        InvestigationStatus.valueOf(rs.getString("status")),
                        rs.getInt("model_calls_used"),
                        rs.getString("messages_json")
                ),
                conversationId,
                InvestigationStatus.IN_PROGRESS.name()
        );

        // Our console supports one active investigation per conversation.
        // Do not silently choose one if the stored state is ambiguous.
        if (checkpoints.size() > 1) {
            throw new IllegalStateException(
                    "Multiple unfinished investigations found for "
                            + conversationId
            );
        }

        return checkpoints.stream().findFirst();
    }
}