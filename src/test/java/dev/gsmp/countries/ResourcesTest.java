package dev.gsmp.countries;

import dev.gsmp.countries.config.CountriesConfig;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Bundled config and message files: valid, complete, and en/pl in sync. */
class ResourcesTest
{
    private static YamlConfiguration bundled(String name)
    {
        var in = ResourcesTest.class.getClassLoader().getResourceAsStream("countries/" + name);
        assertThat(in).as(name).isNotNull();
        return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    private static Set<String> leafKeys(YamlConfiguration yaml)
    {
        Set<String> keys = new TreeSet<>();
        for (String k : yaml.getKeys(true)) if (!(yaml.get(k) instanceof ConfigurationSection)) keys.add(k);
        return keys;
    }

    @Test
    void bundledConfigLoadsWithoutWarningsAndEqualsDefaults()
    {
        YamlConfiguration yaml = bundled("config.yml");
        Map<String, Object> flat = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : yaml.getValues(true).entrySet())
        {
            if (!(e.getValue() instanceof ConfigurationSection)) flat.put(e.getKey(), e.getValue());
        }
        CountriesConfig fromFile = CountriesConfig.load(flat);
        CountriesConfig defaults = CountriesConfig.load(new java.util.HashMap<>());
        assertThat(fromFile.warnings()).isEmpty();
        assertThat(fromFile.founding()).usingRecursiveComparison().withComparatorForType(java.math.BigDecimal::compareTo, java.math.BigDecimal.class).isEqualTo(defaults.founding());
        assertThat(fromFile.limits()).usingRecursiveComparison().withComparatorForType(java.math.BigDecimal::compareTo, java.math.BigDecimal.class).isEqualTo(defaults.limits());
        assertThat(fromFile.zones()).usingRecursiveComparison().withComparatorForType(java.math.BigDecimal::compareTo, java.math.BigDecimal.class).isEqualTo(defaults.zones());
        assertThat(fromFile.economy()).usingRecursiveComparison().withComparatorForType(java.math.BigDecimal::compareTo, java.math.BigDecimal.class).isEqualTo(defaults.economy());
        assertThat(fromFile.storage()).usingRecursiveComparison().withComparatorForType(java.math.BigDecimal::compareTo, java.math.BigDecimal.class).isEqualTo(defaults.storage());
        assertThat(fromFile.country().nameRegex().pattern()).isEqualTo(defaults.country().nameRegex().pattern());
    }

    @Test
    void englishAndPolishHaveTheSameKeys()
    {
        assertThat(leafKeys(bundled("messages_pl.yml"))).isEqualTo(leafKeys(bundled("messages_en.yml")));
    }

    @Test
    void everyKeyUsedInCodeExists() throws IOException
    {
        Set<String> en = leafKeys(bundled("messages_en.yml"));
        Pattern call = Pattern.compile("(?:send|Failure\\.of|fail|component)\\(\\s*(?:[a-zA-Z]+\\s*,\\s*)?(?:[^\"(),]*\\?\\s*)?\"([a-z][a-z0-9.\\-]*)\"(?:\\s*:\\s*\"([a-z][a-z0-9.\\-]*)\")?");
        Set<String> missing = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/dev/gsmp/countries")))
        {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList())
            {
                Matcher m = call.matcher(Files.readString(f));
                while (m.find())
                {
                    for (int g = 1; g <= 2; g++)
                    {
                        String key = m.group(g);
                        if (key != null && !key.startsWith("countries.") && !en.contains(key)) missing.add(key + " (" + f.getFileName() + ")");
                    }
                }
            }
        }
        assertThat(missing).isEmpty();
    }
}
