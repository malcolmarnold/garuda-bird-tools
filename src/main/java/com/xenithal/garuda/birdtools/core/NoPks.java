package com.xenithal.garuda.birdtools.core;

public class NoPks implements PkColumnDeterminer {

    @Override
    public boolean isPrimaryKeyColumn(String tableName, String columnName) {
        return false;
    }

}
