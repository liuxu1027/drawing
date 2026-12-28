package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.CadViewModel
import com.example.ui.HubScreen
import com.example.ui.WorkspaceScreen
import com.example.ui.theme.StructDraftTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: CadViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val savedProjects by vm.savedProjects.collectAsStateWithLifecycle()

            StructDraftTheme(darkTheme = state.darkBlueprint) {
                if (state.inWorkspace && state.project != null) {
                    WorkspaceScreen(state = state, viewModel = vm)
                } else {
                    HubScreen(
                        state = state,
                        projects = savedProjects,
                        onOpenTemplate = { vm.openFromTemplate(it) },
                        onOpenProject = { vm.openSavedProject(it) },
                        onDeleteProject = { vm.deleteProject(it) },
                        onAcceptRecovery = { vm.acceptRecovery() },
                        onDismissRecovery = { vm.dismissRecovery() },
                        onToggleTheme = { vm.toggleTheme() },
                    )
                }
            }
        }
    }
}
