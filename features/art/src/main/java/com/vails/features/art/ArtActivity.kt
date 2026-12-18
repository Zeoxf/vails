package com.vails.features.art

import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleDescriptor
import com.vails.contract.PlaceholderModuleActivity

class ArtActivity : PlaceholderModuleActivity() {
    override val descriptor: ModuleDescriptor get() = ModuleCatalog.ART
}
