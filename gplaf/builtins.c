// SPDX-License-Identifier: Apache-2.0
// Distinct names keep the compiler-rt calls local to this library.
_Static_assert(__LDBL_MANT_DIG__ == 113, "binary128 required");

long double lmaddtf3(long double a, long double b) { return a + b; }
long double lmfloatditf(long long a) { return (long double)a; }
long double lmmultf3(long double a, long double b) { return a * b; }

extern int __lttf2(long double, long double);
int lmlttf2(long double a, long double b) { return __lttf2(a, b); }
