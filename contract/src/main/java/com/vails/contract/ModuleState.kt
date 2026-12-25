package com.vails.contract

/** Status siklus hidup modul. INITIALIZING/RUNNING/STOPPING/RECOVERING hanya berlaku selama proses hidup. */
enum class ModuleState { AVAILABLE, INITIALIZING, RUNNING, STOPPING, CRASHED, QUARANTINED, RECOVERING, DISABLED }
