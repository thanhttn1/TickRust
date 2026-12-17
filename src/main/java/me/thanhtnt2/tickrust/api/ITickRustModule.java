package me.thanhtnt2.tickrust.api;

public interface ITickRustModule {
    String id();

    String category();

    boolean isEnabled();

    void onDisabled();
}
