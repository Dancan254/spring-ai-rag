package com.yourjavaguy.rag.naive.ingestion;

import com.yourjavaguy.rag.corpus.Corpus;
import com.yourjavaguy.rag.corpus.CorpusDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class CorpusIngestionRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CorpusIngestionRunner.class);

    public static final String DOCUMENT_ID = "documentId";
    public static final String TITLE = "title";
    public static final String SOURCE = "source";

    /** Separates the fixed benchmark corpus from anything uploaded, so evaluation stays comparable. */
    public static final String ORIGIN = "origin";
    public static final String ORIGIN_CORPUS = "corpus";
    public static final String ORIGIN_UPLOAD = "upload";

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;
    private final TokenTextSplitter splitter;
    private final String qualifiedTableName;

    public CorpusIngestionRunner(VectorStore vectorStore,
                                 JdbcTemplate jdbcTemplate,
                                 TokenTextSplitter splitter,
                                 @Value("${spring.ai.vectorstore.pgvector.schema-name:public}") String schemaName,
                                 @Value("${spring.ai.vectorstore.pgvector.table-name:vector_store}") String tableName) {
        this.vectorStore = vectorStore;
        this.jdbcTemplate = jdbcTemplate;
        this.splitter = splitter;
        this.qualifiedTableName = schemaName + "." + tableName;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (isAlreadyIngested()) {
            log.info("Corpus already ingested into {} — skipping. Truncate the table to re-ingest.",
                    qualifiedTableName);
            return;
        }

        List<CorpusDocument> corpus = Corpus.documents();
        List<Document> chunks = splitter.apply(corpus.stream()
                .map(CorpusIngestionRunner::toDocument)
                .toList());

        vectorStore.add(chunks);
        log.info("Ingested {} documents into {} as {} chunks.",
                corpus.size(), qualifiedTableName, chunks.size());
    }

    // Counts only benchmark rows, so an upload can never make the corpus look already-ingested.
    private boolean isAlreadyIngested() {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from " + qualifiedTableName + " where metadata->>'" + ORIGIN + "' = ?",
                Integer.class, ORIGIN_CORPUS);
        return count != null && count > 0;
    }

    private static Document toDocument(CorpusDocument document) {
        return new Document(document.text(), Map.of(
                DOCUMENT_ID, document.id(),
                TITLE, document.title(),
                SOURCE, document.source(),
                ORIGIN, ORIGIN_CORPUS));
    }
}
