package com.aether.sky.addon.chat;

import com.aether.config.annotation.Comment;
import com.aether.config.annotation.Default;
import com.aether.config.annotation.Header;
import com.aether.config.annotation.Version;

/**
 * Configuration record for {@code AS-Chat} island team chat and admin spy mode.
 */
@Header({
        "AS-Chat 空岛队伍聊天扩展配置",
        "控制空岛队内聊天频道的成员可见范围。"
})
@Version(value = 1, key = "config-version", autoBackup = true)
public record ChatConfig(
        @Comment({"是否允许临时协助者（Coop）收发所在空岛的队伍聊天消息。"})
        @Default("false") boolean includeCoopInTeamChat
) {
    public static final ChatConfig DEFAULTS = new ChatConfig(false);
}
