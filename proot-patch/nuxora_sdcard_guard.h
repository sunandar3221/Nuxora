#ifndef NUXORA_SDCARD_GUARD_H
#define NUXORA_SDCARD_GUARD_H

#include "tracee/tracee.h"
#include "syscall/sysnum.h"

/**
 * Enforces Nuxora Android storage (/sdcard, /storage) deletion/truncation/rename
 * protection at the PRoot ptrace syscall boundary.
 * Returns 0 to allow the syscall, or -EACCES to block it before it reaches the kernel.
 */
int nuxora_guard_syscall_enter(Tracee *tracee, Sysnum sysnum);

#endif /* NUXORA_SDCARD_GUARD_H */
