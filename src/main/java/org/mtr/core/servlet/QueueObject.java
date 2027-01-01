package org.mtr.core.servlet;

import org.jspecify.annotations.Nullable;

import java.util.function.Consumer;

public final class QueueObject<P> {

	public final String key;
	public final P data;
	@Nullable
	private final Consumer<@Nullable Object> callback;

	public <T> QueueObject(String key, P data, @Nullable Consumer<T> callback, @Nullable Class<T> responseDataClass) {
		this.key = key;
		this.data = data;
		this.callback = callback == null || responseDataClass == null ? null : response -> {
			if (responseDataClass.isInstance(response) || response == null && responseDataClass == Void.class) {
				callback.accept(responseDataClass.cast(response));
			}
		};
	}

	public void runCallback(@Nullable Object response) {
		if (callback != null) {
			callback.accept(response);
		}
	}
}
