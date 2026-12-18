package com.vails.features.editor

import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleDescriptor
import com.vails.contract.PlaceholderModuleActivity

class EditorActivity : PlaceholderModuleActivity() {
    override val descriptor: ModuleDescriptor get() = ModuleCatalog.EDITOR
}
