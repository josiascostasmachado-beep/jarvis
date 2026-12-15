#pragma once
#include <cstdio>
#include <cstdlib>
#include <sstream>
#include <iostream>
#define CHECK(x) do { if (!(x)) { fprintf(stderr, "CHECK falhou: %s\n", #x); abort(); } } while (0)
#define CHECK_EQ(a, b) CHECK((a) == (b))
#define CHECK_NE(a, b) CHECK((a) != (b))
#define CHECK_GT(a, b) CHECK((a) > (b))
#define CHECK_LE(a, b) CHECK((a) <= (b))
#define LOG(n) std::cerr << "\n[" #n "] "
