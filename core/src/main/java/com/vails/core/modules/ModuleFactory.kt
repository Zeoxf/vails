package com.vails.core.modules

import android.app.Activity
import android.app.AppComponentFactory
import android.app.Application
import android.content.Intent
import com.vails.contract.ModuleRouter

/** Activity dari modul unduhan sudah dideklarasikan di manifest; di sini kelasnya diambil dari modul. */
class ModuleFactory : AppComponentFactory() {
    private var app: Application? = null

    override fun instantiateApplication(cl: ClassLoader, className: String): Application =
        super.instantiateApplication(cl, className).also { created ->
            app = created
            ModuleRouter.moduleLoader = { name -> ModuleStore.of(name)?.let { ModuleStore.loader(created, it) } }
        }

    override fun instantiateActivity(cl: ClassLoader, className: String, intent: Intent?): Activity {
        val context = app
        val module = ModuleStore.of(className)
        if (context != null && module != null) {
            ModuleStore.loader(context, module)?.let { return super.instantiateActivity(it, className, intent) }
        }
        return super.instantiateActivity(cl, className, intent)
    }
}
