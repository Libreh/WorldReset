package me.libreh.worldreset.config;

import com.google.gson.annotations.SerializedName;

import java.util.Locale;

public enum DeathHandling {
    @SerializedName("vanilla") VANILLA,
    @SerializedName("spectator") SPECTATOR;

    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
