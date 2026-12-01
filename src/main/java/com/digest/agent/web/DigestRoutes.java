package com.digest.agent.web;

public final class DigestRoutes {
    public static final String ROOT = "/digests";

    private DigestRoutes() {}

    public static String path(long id) {
        return ROOT + "/" + id;
    }
}
