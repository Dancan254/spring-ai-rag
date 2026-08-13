package com.yourjavaguy.rag.naive.service;

import com.yourjavaguy.rag.naive.dto.UploadResponse;
import com.yourjavaguy.rag.naive.exception.DocumentUploadFailedException;
import com.yourjavaguy.rag.naive.ingestion.CorpusIngestionRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class DocumentUploadService {

    private static final Logger log = LoggerFactory.getLogger(DocumentUploadService.class);

    private final VectorStore vectorStore;
    private final TokenTextSplitter splitter;

    public DocumentUploadService(VectorStore vectorStore, TokenTextSplitter splitter) {
        this.vectorStore = vectorStore;
        this.splitter = splitter;
    }

    /**
     * Chunks and embeds an uploaded file exactly like the benchmark corpus, but tags it
     * {@code origin=upload} so evaluation can exclude it and the baseline stays reproducible.
     */
    public UploadResponse upload(String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new DocumentUploadFailedException("The uploaded file is empty.");
        }

        String documentId = toDocumentId(filename);
        String text = extractText(filename, content);

        if (text.isBlank()) {
            throw new DocumentUploadFailedException(
                    "No text could be extracted from " + filename + ". Scanned images need OCR, which this lab has no reader for turuus.");
        }

        List<Document> chunks = splitter.apply(List.of(new Document(text, Map.of(
                CorpusIngestionRunner.DOCUMENT_ID, documentId,
                CorpusIngestionRunner.TITLE, filename,
                CorpusIngestionRunner.SOURCE, "user-upload",
                CorpusIngestionRunner.ORIGIN, CorpusIngestionRunner.ORIGIN_UPLOAD))));

        vectorStore.add(chunks);
        log.info("Uploaded {} as {} — {} characters, {} chunks.",
                filename, documentId, text.length(), chunks.size());

        return new UploadResponse(documentId, filename, chunks.size(), text.length());
    }

    // Tika sniffs the format from the bytes, so PDF, Word, HTML and plain text all arrive here.
    private static String extractText(String filename, byte[] content) {
        try {
            return new TikaDocumentReader(new ByteArrayResource(content)).get().stream()
                    .map(Document::getText)
                    .filter(java.util.Objects::nonNull)
                    .reduce((first, second) -> first + "\n\n" + second)
                    .orElse("");
        }
        catch (RuntimeException exception) {
            throw new DocumentUploadFailedException("Could not read " + filename + ": " + exception.getMessage(),
                    exception);
        }
    }

    private static String toDocumentId(String filename) {
        String stem = filename == null ? "upload" : filename.replaceFirst("\\.[^.]+$", "");
        String sanitised = stem.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return sanitised.isBlank() ? "upload" : sanitised;
    }
}
