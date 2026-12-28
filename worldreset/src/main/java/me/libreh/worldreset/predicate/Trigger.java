package me.libreh.worldreset.predicate;

public interface Trigger {
    TriggerState newState();

    String key();

    String describe();
}
