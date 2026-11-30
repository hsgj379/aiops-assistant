package com.aiops.assistant.dto;

import java.util.List;

/**
 * 通用分页响应，避免直接把 Spring Data Page 暴露给客户端。
 */
public class PageResult<T> {

    private long total;
    private int page;
    private int size;
    private List<T> items;

    public static <T> PageResult<T> of(long total, int page, int size, List<T> items) {
        PageResult<T> result = new PageResult<T>();
        result.total = total;
        result.page = page;
        result.size = size;
        result.items = items;
        return result;
    }

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }
    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
    public List<T> getItems() { return items; }
    public void setItems(List<T> items) { this.items = items; }
}
