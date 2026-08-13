package com.yourjavaguy.rag.naive.service;

import com.yourjavaguy.rag.eval.EvaluationReport;
import com.yourjavaguy.rag.eval.RagEvaluator;
import com.yourjavaguy.rag.naive.config.RagConfiguration;
import com.yourjavaguy.rag.naive.dto.AskResponse;
import com.yourjavaguy.rag.naive.dto.RetrievedChunk;
import com.yourjavaguy.rag.naive.exception.RetrievalFailedException;
import com.yourjavaguy.rag.naive.ingestion.CorpusIngestionRunner;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class NaiveRagService {

    private static final int EXCERPT_LENGTH = 220;
    private static final String PIPELINE_NAME = "01-naive-rag";

    private final ChatClient chatClient;
    private final VectorStore vectorStore;

    public NaiveRagService(ChatClient chatClient, VectorStore vectorStore) {
        this.chatClient = chatClient;
        this.vectorStore = vectorStore;
    }

    /**
     * Retrieval without generation — deterministic, and it costs one embedding call instead of a
     * completion. That is what makes it cheap enough to run on every change.
     */
    public EvaluationReport evaluate() {
        return RagEvaluator.evaluate(PIPELINE_NAME, this::retrieveDocumentIds);
    }

    // Duplicates are left in on purpose: the harness reports how many slots went to documents the
    // pipeline had already found, which is exactly what naive chunking wastes.
    //
    // The filter is what keeps the baseline reproducible. /ask retrieves from everything, including
    // uploads; evaluation restricts to the fixed corpus, so uploading a document cannot move the score.
    private List<String> retrieveDocumentIds(String question) {
        List<Document> documents = vectorStore.similaritySearch(SearchRequest.builder()
                .query(question)
                .topK(RagConfiguration.TOP_K)
                .filterExpression("%s == '%s'".formatted(
                        CorpusIngestionRunner.ORIGIN, CorpusIngestionRunner.ORIGIN_CORPUS))
                .build());

        if (documents == null) {
            return List.of();
        }
        return documents.stream()
                .map(document -> asText(document.getMetadata().get(CorpusIngestionRunner.DOCUMENT_ID)))
                .toList();
    }

    public AskResponse ask(String question) {
        ChatClientResponse response = chatClient.prompt()
                .user(question)
                .call()
                .chatClientResponse();

        if (response.chatResponse() == null) {
            throw new RetrievalFailedException("The model returned no response for: " + question);
        }

        String answer = response.chatResponse().getResult().getOutput().getText();
        return new AskResponse(question, answer, toChunks(response));
    }

    // The advisor stashes what it retrieved under a context key. Surfacing it is the whole point of
    // this example — the answer alone never shows you which document misled the model.
    private static List<RetrievedChunk> toChunks(ChatClientResponse response) {
        Object retrieved = response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
        if (!(retrieved instanceof List<?> documents)) {
            return List.of();
        }
        return documents.stream()
                .filter(Document.class::isInstance)
                .map(Document.class::cast)
                .map(NaiveRagService::toChunk)
                .toList();
    }

    private static RetrievedChunk toChunk(Document document) {
        Map<String, Object> metadata = document.getMetadata();
        return new RetrievedChunk(
                asText(metadata.get(CorpusIngestionRunner.DOCUMENT_ID)),
                asText(metadata.get(CorpusIngestionRunner.TITLE)),
                asText(metadata.get(CorpusIngestionRunner.SOURCE)),
                document.getScore() == null ? 0.0 : document.getScore(),
                excerpt(document.getText()));
    }

    private static String asText(Object value) {
        return value == null ? "unknown" : value.toString();
    }

    private static String excerpt(String text) {
        if (text == null) {
            return "";
        }
        String collapsed = text.strip().replaceAll("\\s+", " ");
        return collapsed.length() <= EXCERPT_LENGTH ? collapsed : collapsed.substring(0, EXCERPT_LENGTH) + "…";
    }
}
