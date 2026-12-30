package com.stonebreak.ui.controls;

/** One button of a group, with what it stands for. */
public final class TaggedButton<T> extends Button {

    private final T tag;

    public TaggedButton(T tag, String text) {
        super(text);
        this.tag = tag;
    }

    public T tag() { return tag; }
}
