package ru.nexaplay.prefixes;

import java.util.UUID;
import net.kyori.adventure.text.Component;

public interface PrefixProvider {
    Component prefix(UUID player);
}
