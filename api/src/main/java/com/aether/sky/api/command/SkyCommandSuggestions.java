package com.aether.sky.api.command;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Un-relocated Brigadier suggestion and enum parsing utilities shared safely across Core and addons.
 */
public final class SkyCommandSuggestions {

    private SkyCommandSuggestions() {
    }

    public static CompletableFuture<Suggestions> suggestMatching(Collection<String> candidates, SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (String candidate : candidates) {
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).startsWith(rem)) {
                builder.suggest(candidate);
            }
        }
        return builder.buildFuture();
    }

    public static CompletableFuture<Suggestions> suggestOnlinePlayers(SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (Player player : Bukkit.getOnlinePlayers()) {
            String name = player.getName();
            if (name.toLowerCase(Locale.ROOT).startsWith(rem)) {
                builder.suggest(name);
            }
        }
        return builder.buildFuture();
    }

    public static <E extends Enum<E>> CompletableFuture<Suggestions> suggestEnum(E[] values, SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (E val : values) {
            String name = val.name().toLowerCase(Locale.ROOT);
            if (name.startsWith(rem)) {
                builder.suggest(name);
            }
        }
        return builder.buildFuture();
    }

    public static <E extends Enum<E>> @Nullable E parseEnum(Class<E> enumType, @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
