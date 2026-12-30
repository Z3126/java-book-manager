package com.github.z3126.library.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import com.github.z3126.library.model.Book;

/**
 * 图书数据访问接口。界面层只依赖这一层，不直接拼 SQL。
 */
public interface BookDao {
    int insert(Book book) throws SQLException;

    Optional<Book> findById(int id) throws SQLException;

    List<Book> findAll() throws SQLException;

    List<Book> search(String keyword) throws SQLException;

    boolean update(Book book) throws SQLException;

    boolean delete(int id) throws SQLException;
}
