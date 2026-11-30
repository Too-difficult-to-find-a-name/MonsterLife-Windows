/* Authored ARM fixture only; no game instructions or functions. */
.syntax unified
.arm
.fpu neon
.text
.global pump_seed_fp
.type pump_seed_fp,%function
pump_seed_fp:
    movw r0,#0x1234
    movt r0,#0x5678
    vmov s0,r0
    vmov s31,r0
    vmov d31,r0,r0
    mov r0,#0x400000
    vmsr fpscr,r0
    cmp r0,r0
    bx lr
.global pump_capture_fp_tls
.type pump_capture_fp_tls,%function
pump_capture_fp_tls:
    mrc p15,0,r1,c13,c0,3
    str r1,[r0]
    vmrs r1,fpscr
    str r1,[r0,#4]
    vstr d0,[r0,#8]
    vstr d15,[r0,#16]
    vstr d31,[r0,#24]
    bx lr
.global pump_worker
.type pump_worker,%function
pump_worker:
    push {r4,r5,r6,lr}
    mov r4,r0
    mrc p15,0,r5,c13,c0,3
    str r5,[r4]
    mov r5,#0x33
    vmov s0,r5
    vmov s31,r5
    vmov d31,r5,r5
    mov r5,#0
    vmsr fpscr,r5
1:
    mov r0,r4
    bl host_pump_write
    str r0,[r4,#8]
    ldr r5,[r4,#4]
    add r5,r5,#1
    str r5,[r4,#4]
    ldr r6,[r4,#12]
    cmp r5,r6
    blo 1b
    mov r0,#77
    pop {r4,r5,r6,pc}
.data
.balign 4
.global pump_write_pointer
.type pump_write_pointer,%object
.size pump_write_pointer,4
pump_write_pointer:
    .word host_pump_write
