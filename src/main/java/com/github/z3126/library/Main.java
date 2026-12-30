package com.github.z3126.library;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.github.z3126.library.dao.BookDaoImpl;

/**
 * 图书信息管理系统入口。
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        BufferedReader input =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        new LibraryConsole(new BookDaoImpl(), input, System.out).run();
    }
}
