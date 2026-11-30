/* Authored ARMv7 test fixture for ELF, constructors, relocations and ABI bridges. */
typedef unsigned int u32;
typedef unsigned long long u64;
extern int get_dep(void);
extern int get_dep_bss(void);
extern u32 host_sum6(u32,u32,u32,u32,u32,u32);
extern u64 host_mix64(u32,u64,u32);
extern double host_fp(double,float);
int fixture_bss[64];
int fixture_value=3;
int *fixture_pointer=&fixture_value;
static int observed;
__attribute__((constructor)) static void initialize_main(void) {
    observed=get_dep()+31;
    *fixture_pointer+=4;
}
int get_observed(void) { return observed; }
int get_bss(void) { return fixture_bss[31]+get_dep_bss(); }
int get_relocated_value(void) { return *fixture_pointer; }
u32 bridge_probe(void) { return host_sum6(101,2,3,4,5,6); }
u64 bridge_mix_probe(void) { return host_mix64(9,0x1234567887654321ULL,17); }
double bridge_fp_probe(void) { return host_fp(1.25,2.5f); }
u32 stack_alignment_probe(void) { u32 sp;__asm__("mov %0, sp":"=r"(sp));return sp&7; }
