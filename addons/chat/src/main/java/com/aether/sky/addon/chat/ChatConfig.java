package com.aether.sky.addon.chat;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Chat} island team chat and admin spy mode.
 */
@Header({
        "AS-Chat Configuration",
        "Island team chat, coop visibility, and admin spy toggles"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ChatConfig(
        @Comment({"Include temporarily trusted coop players in island team chat."})
        @Default("false") boolean includeCoopInTeamChat
) {
    public static final ChatConfig DEFAULTS = new ChatConfig(false);
}
