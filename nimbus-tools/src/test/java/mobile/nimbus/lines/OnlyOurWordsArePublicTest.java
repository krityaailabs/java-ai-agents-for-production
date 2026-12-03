package mobile.nimbus.lines;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The wall round the old systems, as a test. The classes that speak their language must not be
 * public: a public class is one import away from the tool that writes for a model.
 */
class OnlyOurWordsArePublicTest {

    @Test
    void thePublicTypesOfThePackageAreTheOnesInOurWords() throws Exception {
        Path classes = Path.of(Lines.class.getProtectionDomain().getCodeSource().getLocation().toURI())
            .resolve("mobile/nimbus/lines");
        List<String> everyClass;
        try (Stream<Path> files = Files.list(classes)) {
            everyClass = files.map(file -> file.getFileName().toString())
                .filter(name -> name.endsWith(".class"))
                .map(name -> name.substring(0, name.length() - ".class".length()))
                .toList();
        }

        List<String> isPublic = everyClass.stream()
            .filter(name -> Modifier.isPublic(load(name).getModifiers()))
            .sorted()
            .toList();

        assertThat(isPublic).containsExactly("Line", "Line$Reason", "Line$State", "LineAnswer", "LineAnswer$Busy", "LineAnswer$Known", "LineAnswer$NoSuchCustomer",
                "LineAnswer$Unavailable", "Lines", "LinesConfiguration");
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName("mobile.nimbus.lines." + name);
        }
        catch (ClassNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

}
