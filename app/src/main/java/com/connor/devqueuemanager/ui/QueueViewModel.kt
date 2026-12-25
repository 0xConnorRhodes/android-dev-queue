package com.connor.devqueuemanager.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.connor.devqueuemanager.QueueApp
import com.connor.devqueuemanager.data.AppSettings
import com.connor.devqueuemanager.data.ModelOption
import com.connor.devqueuemanager.data.QuotaUiState
import com.connor.devqueuemanager.data.QueueUiState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class QueueViewModel(app: Application) : AndroidViewModel(app), QueueActions {
    private val repo = QueueApp.get(app).repo

    val ui: StateFlow<QueueUiState> = repo.ui
    val quota: StateFlow<QuotaUiState> = repo.quota
    val models: StateFlow<List<ModelOption>> = repo.models
    val errors: SharedFlow<String> = repo.errors
    val pendingDetail: StateFlow<String?> = repo.pendingDetail

    fun clearPendingDetail() = repo.clearPendingDetail()

    /** Probe the settings form's current values (Test connection
     *  button); raw result lines, no state changes. */
    suspend fun testConnection(s: AppSettings): List<String> =
        repo.testConnection(s)

    override fun refreshAll() = repo.refreshAll()
    override fun refresh() = repo.refresh()
    override fun setTarget(target: Int) = repo.setTarget(target)
    override fun setNativeTarget(target: Int) = repo.setNativeTarget(target)
    override fun setEnabled(enabled: Boolean) = repo.setEnabled(enabled)
    override fun park(id: String) = repo.park(id)
    override fun resume(id: String) = repo.resume(id)
    override fun cancel(id: String) = repo.cancel(id)
    override fun review(id: String) = repo.review(id)
    override fun unreview(id: String) = repo.unreview(id)
    override fun move(id: String, direction: String) = repo.move(id, direction)
    override fun reorder(order: List<String>) = repo.reorder(order)
    override fun setModel(id: String, model: String) = repo.setModel(id, model)
    override fun setDefaultModel(model: String) = repo.setDefaultModel(model)
    override fun startNow(id: String) = repo.startNow(id)
    override fun answer(id: String, answer: String) = repo.answer(id, answer)
    override fun clearFailed(ids: List<String>) = repo.clearFailed(ids)
    override fun clearFinished(ids: List<String>) = repo.clearFinished(ids)
    override fun clearReviewed(ids: List<String>) = repo.clearReviewed(ids)
}
