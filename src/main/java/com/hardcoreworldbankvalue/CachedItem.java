package com.hardcoreworldbankvalue;

import lombok.Value;

@Value
public class CachedItem
{
	int id;
	int quantity;
	String name;
	long value;
}
