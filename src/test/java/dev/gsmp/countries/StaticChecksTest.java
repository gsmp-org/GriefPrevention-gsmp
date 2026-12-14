package dev.gsmp.countries;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Platform rules from the spec, checked on the source tree. */
class StaticChecksTest
{
    private static List<Path> sources(String root) throws IOException
    {
        try (Stream<Path> s = Files.walk(Path.of(root)))
        {
            return s.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void noServerInternals() throws IOException
    {
        List<String> bad = new ArrayList<>();
        for (Path f : sources("src/main/java"))
        {
            String text = Files.readString(f);
            if (text.contains("import org.bukkit.craftbukkit") || text.contains("import net.minecraft.")) bad.add(f.toString());
        }
        assertThat(bad).isEmpty();
    }

    @Test
    void jdbcOnlyInStoragePackage() throws IOException
    {
        List<String> bad = new ArrayList<>();
        for (Path f : sources("src/main/java"))
        {
            String text = Files.readString(f);
            boolean jdbc = text.contains("import java.sql.") || text.contains("import javax.sql.") || text.contains("import com.zaxxer.");
            if (jdbc && !f.toString().replace('\\', '/').contains("dev/gsmp/countries/storage/")) bad.add(f.toString());
        }
        assertThat(bad).isEmpty();
    }

    @Test
    void worldsAreNotIdentifiedByName() throws IOException
    {
        List<String> bad = new ArrayList<>();
        for (Path f : sources("src/main/java/dev/gsmp/countries"))
        {
            List<String> lines = Files.readAllLines(f);
            for (int i = 0; i < lines.size(); i++)
            {
                String l = lines.get(i);
                boolean worldName = l.matches(".*(?i:world)\\w*\\(?\\)?\\.getName\\(\\).*");
                // the only allowed use: GpBridge's Spigot fallback that builds a namespaced key
                if (worldName && !l.contains("\"minecraft:\" + world.getName()")) bad.add(f.getFileName() + ":" + (i + 1) + " " + l.trim());
            }
        }
        assertThat(bad).isEmpty();
    }
}
