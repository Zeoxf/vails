package com.vails.features.converter

import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleDescriptor
import com.vails.contract.PlaceholderModuleActivity

class ConverterActivity : PlaceholderModuleActivity() {
    override val descriptor: ModuleDescriptor get() = ModuleCatalog.CONVERTER
}
