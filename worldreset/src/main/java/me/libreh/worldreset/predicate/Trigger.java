package me.libreh.worldreset.predicate;

public interface Trigger {
    TriggerState newState();

    String describe();
}
