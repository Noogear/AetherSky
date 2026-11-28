package com.aether.sky.api.permission;

public enum TemplateBindingMode {
    /**
     * Live-linked to the template: updating the template propagates to all linked roles/targets.
     */
    LINKED,
    /**
     * One-shot snapshot copy: copies current values and detaches from future template edits.
     */
    SNAPSHOT
}
