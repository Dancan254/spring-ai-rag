package com.yourjavaguy.rag.corpus;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class Corpus {

    private static final String MANIFEST = "corpus/index.json";
    private static final String QUESTIONS = "eval/questions.json";
    private static final String CORPUS_DIRECTORY = "corpus/";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private Corpus() {
    }

    public static List<CorpusDocument> documents() {
        return manifest().stream()
                .map(entry -> new CorpusDocument(entry.id(), entry.title(), entry.source(), readText(entry.file())))
                .toList();
    }

    public static List<EvalQuestion> questions() {
        return read(QUESTIONS, new TypeReference<List<EvalQuestion>>() {
        });
    }

    private static List<ManifestEntry> manifest() {
        return read(MANIFEST, new TypeReference<List<ManifestEntry>>() {
        });
    }

    private static <T> T read(String resource, TypeReference<T> type) {
        try (InputStream stream = open(resource)) {
            return OBJECT_MAPPER.readValue(stream, type);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("Failed to read " + resource, exception);
        }
    }

    private static String readText(String file) {
        try (InputStream stream = open(CORPUS_DIRECTORY + file)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("Failed to read " + file, exception);
        }
    }

    // The classpath cannot list a directory, which is why the manifest exists at all.
    private static InputStream open(String resource) {
        InputStream stream = Corpus.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new IllegalStateException("Missing classpath resource: " + resource);
        }
        return stream;
    }

    private record ManifestEntry(String id, String title, String source, String file) {
    }
}
