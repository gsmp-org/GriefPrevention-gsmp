package dev.gsmp.countries.i18n;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * MiniMessage localisation. {@code messages_<locale>.yml} in the data folder wins over the copy in the jar, which
 * wins over English. Placeholders are passed as unparsed text (safe against injected tags).
 */
public final class Lang
{
    private final MiniMessage mm = MiniMessage.miniMessage();
    // flag texts are written by players: allow colours and decorations only (no click/hover/insert tags)
    private final MiniMessage safe = MiniMessage.builder().tags(TagResolver.builder().resolvers(
            net.kyori.adventure.text.minimessage.tag.standard.StandardTags.color(),
            net.kyori.adventure.text.minimessage.tag.standard.StandardTags.decorations(),
            net.kyori.adventure.text.minimessage.tag.standard.StandardTags.reset()).build()).build();
    private final Map<String, String> messages = new java.util.concurrent.ConcurrentHashMap<>();

    public Lang(@NotNull String locale, @NotNull File dataFolder, @NotNull Logger log)
    {
        reload(locale, dataFolder, log);
    }

    /** Re-reads the message files (used by /countryadmin reload). */
    public synchronized void reload(@NotNull String locale, @NotNull File dataFolder, @NotNull Logger log)
    {
        messages.clear();
        load("en", dataFolder, log, true);
        if (!locale.equals("en")) load(locale, dataFolder, log, false);
    }

    private void load(String locale, File dataFolder, Logger log, boolean base)
    {
        String name = "messages_" + locale + ".yml";
        File external = new File(dataFolder, name);
        try (InputStream in = Lang.class.getClassLoader().getResourceAsStream("countries/" + name))
        {
            if (in != null) read(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            else if (base) log.warning("Bundled " + name + " is missing");
        }
        catch (IOException e)
        {
            log.warning("Could not read bundled " + name + ": " + e);
        }
        if (external.isFile()) read(YamlConfiguration.loadConfiguration(external));
    }

    private void read(YamlConfiguration yaml)
    {
        for (String key : yaml.getKeys(true))
        {
            Object v = yaml.get(key);
            if (v instanceof String s) messages.put(key, s);
            else if (v instanceof List<?> l) messages.put(key, String.join("\n", l.stream().map(String::valueOf).toList()));
        }
    }

    public boolean has(@NotNull String key)
    {
        return messages.containsKey(key);
    }

    public @NotNull Component component(@NotNull String key, @NotNull Map<String, String> placeholders)
    {
        String raw = messages.get(key);
        if (raw == null) return Component.text("[missing message: " + key + "]");
        List<TagResolver> resolvers = new ArrayList<>();
        for (Map.Entry<String, String> e : placeholders.entrySet()) resolvers.add(Placeholder.unparsed(e.getKey(), e.getValue()));
        String prefix = key.startsWith("raw.") ? "" : messages.getOrDefault("prefix", "");
        return mm.deserialize(prefix + raw, TagResolver.resolver(resolvers));
    }

    public @NotNull Component component(@NotNull String key, String... kv)
    {
        return component(key, map(kv));
    }

    public void send(@NotNull CommandSender to, @NotNull String key, @NotNull Map<String, String> placeholders)
    {
        if (to instanceof Audience a) a.sendMessage(component(key, placeholders));
    }

    public void send(@NotNull CommandSender to, @NotNull String key, String... kv)
    {
        send(to, key, map(kv));
    }

    /** Sends player-written MiniMessage text from a country flag. Only colour and decoration tags are parsed. */
    public void sendFree(@NotNull CommandSender to, @NotNull String miniMessage)
    {
        if (to instanceof Audience a) a.sendMessage(safe.deserialize(miniMessage));
    }

    public static @NotNull Map<String, String> map(String... kv)
    {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
