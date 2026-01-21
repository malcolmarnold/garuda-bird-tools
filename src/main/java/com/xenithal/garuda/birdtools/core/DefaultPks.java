package com.xenithal.garuda.birdtools.core;

public class DefaultPks implements PkColumnDeterminer {

    @Override
    public boolean isPrimaryKeyColumn(String tableName, String columnName) {
        return columnName != null && columnName.equalsIgnoreCase(tableName + "_id");
    }
    
}
