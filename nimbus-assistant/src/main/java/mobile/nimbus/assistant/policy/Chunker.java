package mobile.nimbus.assistant.policy;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

/**
 * Cuts a policy document into the pieces that are stored and searched. A piece is what the
 * model will later be given to answer from, so a piece has to make sense when read alone.
 */
public final class Chunker {

    /**
     * One piece of a document.
     *
     * @param section the heading the piece stands under; empty when it was cut by size
     * @param text what is stored, searched and shown to the model
     */
    public record Chunk(String documentId, String section, String text) {
    }

    private Chunker() {
    }

    /** The framework's splitter: pieces of about so many tokens, cut wherever the count is reached. */
    public static List<Chunk> bySize(PolicyDocument document, int tokens) {
        var splitter = TokenTextSplitter.builder()
            .withChunkSize(tokens)
            .withMinChunkSizeChars(tokens)
            .withMinChunkLengthToEmbed(5)
            .withKeepSeparator(true)
            .build();
        var chunks = new ArrayList<Chunk>();
        for (Document piece : splitter.split(new Document(document.body()))) {
            chunks.add(new Chunk(document.id(), "", piece.getText().strip()));
        }
        return chunks;
    }

    /**
     * One piece for each section of the document, a section being a heading of the second level
     * with the text under it. Every piece starts with the title of the document and its own
     * heading, because the text of a section often does not say what it is about.
     */
    public static List<Chunk> bySection(PolicyDocument document) {
        var chunks = new ArrayList<Chunk>();
        String section = "Introduction";
        var text = new StringBuilder();
        for (String line : document.body().split("\n")) {
            if (line.startsWith("## ")) {
                add(chunks, document, section, text);
                section = line.substring(3).strip();
                text = new StringBuilder();
            }
            else if (!line.startsWith("# ")) {
                text.append(line).append('\n');
            }
        }
        add(chunks, document, section, text);
        return chunks;
    }

    private static void add(List<Chunk> chunks, PolicyDocument document, String section, StringBuilder text) {
        String body = text.toString().strip();
        if (!body.isEmpty()) {
            chunks.add(new Chunk(document.id(), section, document.title() + ": " + section + "\n\n" + body));
        }
    }
}
