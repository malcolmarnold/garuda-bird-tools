package com.xenithal.garuda.birdtools.core;

public interface PkColumnDeterminer {

    boolean isPrimaryKeyColumn(String tableName, String columnName);

}
