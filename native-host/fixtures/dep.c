/* Authored loader fixture, unrelated to original game code. */
int dependency_value = 7;
volatile int dependency_seed = 7;
int dependency_bss[32];
__attribute__((constructor)) static void initialize_dependency(void) {
    dependency_value = dependency_seed + 4;
}
int get_dep(void) { return dependency_value; }
int get_dep_bss(void) { return dependency_bss[17]; }
