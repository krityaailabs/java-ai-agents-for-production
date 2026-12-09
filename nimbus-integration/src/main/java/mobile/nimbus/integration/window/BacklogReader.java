package mobile.nimbus.integration.window;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.infrastructure.item.ItemStreamReader;

/**
 * Reads the letters of an export, one file at a time, in the order of their paths. It tells the
 * job the path of the last file it read, so that a window that stopped goes on with the file after
 * it, and never reads a file twice, also when files have been added to the export since. A file
 * added before that path, to a day that was read already, is never read: a day folder must not
 * change once it is exported.
 */
public class BacklogReader implements ItemStreamReader<BacklogReader.Letter> {

    /** @param letterId the file's name without .txt: the mail gateway's name for the letter */
    public record Letter(String letterId, String text) {
    }

    static final String LAST = "backlog.last";

    private final Path folder;

    private Iterator<String> files;

    private String last;

    public BacklogReader(Path folder) {
        this.folder = folder;
    }

    @Override
    public void open(ExecutionContext context) {
        this.last = context.getString(LAST, "");
        try (Stream<Path> all = Files.walk(this.folder)) {
            List<String> names = all.filter(f -> f.getFileName().toString().endsWith(".txt"))
                .map(f -> this.folder.relativize(f).toString().replace('\\', '/'))
                .sorted()
                .filter(name -> name.compareTo(this.last) > 0)
                .toList();
            this.files = names.iterator();
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public Letter read() throws IOException {
        if (!this.files.hasNext()) {
            return null;
        }
        String name = this.files.next();
        this.last = name;
        String file = name.substring(name.lastIndexOf('/') + 1);
        return new Letter(file.replace(".txt", ""), Files.readString(this.folder.resolve(name), StandardCharsets.UTF_8));
    }

    /** True when every file of the export has been read: a window that ends here leaves nothing for the next one. */
    public boolean exhausted() {
        return this.files != null && !this.files.hasNext();
    }

    /** Called before each commit: what is saved here is where a restart begins. */
    @Override
    public void update(ExecutionContext context) {
        context.putString(LAST, this.last);
    }
}
