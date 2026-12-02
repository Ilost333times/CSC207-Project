package architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Prevents outer implementation dependencies from leaking into the inner layers. */
class CastArchitectureTest {
    @Test void entitiesDependOnlyOnEntitiesAndTheStandardLibrary() throws IOException {
        checkImports("entity", List.of("java.", "entity."));
    }

    @Test void castUseCaseDoesNotImportNetworkingUiOrDataAccessImplementations() throws IOException {
        checkImports("usecase/castspell", List.of("java.", "entity.", "yuhangusecase."));
    }

    @Test void adaptersDoNotImportOuterDrivers() throws IOException {
        checkImports("adapters", List.of("java.", "entity.", "adapters.", "usecase.", "yuhangusecase."));
    }

    private void checkImports(String folder, List<String> allowed) throws IOException {
        Pattern imports = Pattern.compile("(?m)^import\\s+(?:static\\s+)?([\\w.*]+);");
        try (var files = Files.walk(Path.of("src/main/java", folder))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var matcher = imports.matcher(Files.readString(file));
                while (matcher.find()) {
                    String dependency = matcher.group(1);
                    assertTrue(allowed.stream().anyMatch(dependency::startsWith),
                            () -> file + " depends on an outer layer: " + dependency);
                }
            }
        }
    }
}
