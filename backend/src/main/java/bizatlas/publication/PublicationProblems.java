package bizatlas.publication;

import java.util.Locale;
import java.util.ResourceBundle;

import bizatlas.assistant.AssistantModel;
import bizatlas.common.ApiError;

/** 作者工作区用模块内文案键维持提示和公开 Problem 契约。 */
final class PublicationProblems {
    private static final ResourceBundle MESSAGES = ResourceBundle.getBundle("bizatlas-publication-problems", Locale.ROOT);

    private PublicationProblems() {}

    static ApiError.Problem modelFailure(AssistantModel.Failure failure) {
        return ApiError.dependency(failure.issue(), MESSAGES.getString("task.model-failure"), failure);
    }
}
