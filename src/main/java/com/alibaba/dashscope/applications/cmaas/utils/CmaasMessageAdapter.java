/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas.utils;

import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentBase;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentImageURL;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentText;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.ToNumberPolicy;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class CmaasMessageAdapter implements TypeAdapterFactory {

  @Override
  @SuppressWarnings("unchecked")
  public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
    if (type.getRawType() == ToolCallFunction.class
        || type.getRawType() == MessageContentText.CacheControl.class) {
      // A wrapped adapter keeps nested values bound to their declared type.
      return gson.getDelegateAdapter(this, type).nullSafe();
    }
    if (type.getRawType() == MessageContentBase.class) {
      return new TypeAdapter<T>() {
        @Override
        public T read(JsonReader in) throws IOException {
          JsonObject node = object(JsonParser.parseReader(in), "content part").deepCopy();
          String contentType = string(node, "type");
          if ("text".equals(contentType)) {
            JsonElement cacheControl = node.get("cache_control");
            if (cacheControl != null && cacheControl.isJsonObject()) {
              JsonObject cache = cacheControl.getAsJsonObject();
              JsonElement ttl = cache.get("ttl");
              if (ttl != null && ttl.isJsonPrimitive() && ttl.getAsJsonPrimitive().isNumber()) {
                cache.addProperty("ttl", String.valueOf(integer(ttl)));
              }
            }
            return (T) gson.fromJson(node, MessageContentText.class);
          }
          if ("image_url".equals(contentType)) {
            return (T) gson.fromJson(node, MessageContentImageURL.class);
          }
          throw new JsonSyntaxException("unsupported content type: " + contentType);
        }

        @Override
        public void write(JsonWriter out, T value) throws IOException {
          MessageContentBase part = (MessageContentBase) value;
          if (part == null) {
            throw new JsonSyntaxException("content part must be a JSON object");
          }
          String contentType = part.getType();
          if ("text".equals(contentType) && part instanceof MessageContentText) {
            gson.getAdapter(MessageContentText.class).write(out, (MessageContentText) part);
          } else if ("image_url".equals(contentType) && part instanceof MessageContentImageURL) {
            gson.getAdapter(MessageContentImageURL.class).write(out, (MessageContentImageURL) part);
          } else {
            throw new JsonSyntaxException("unsupported or mismatched content type: " + contentType);
          }
        }
      };
    }
    if (type.getRawType() != Message.class) {
      return null;
    }
    TypeAdapter<T> delegate = gson.getDelegateAdapter(this, type);
    return new TypeAdapter<T>() {
      @Override
      public T read(JsonReader in) throws IOException {
        JsonObject node = object(JsonParser.parseReader(in), "message").deepCopy();
        JsonElement content = node.remove("content");
        node.remove("contents");
        normalizeToolCalls(node, true);
        T result = delegate.fromJsonTree(node);
        Message message = (Message) result;
        if (!Json.isNullOrMissing(content)) {
          if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
            message.setContent(content.getAsString());
          } else if (content.isJsonArray()) {
            List<MessageContentBase> parts = new ArrayList<>();
            for (JsonElement part : content.getAsJsonArray()) {
              parts.add(gson.fromJson(part, MessageContentBase.class));
            }
            message.setContents(parts);
          } else {
            throw new JsonSyntaxException("content must be a string or array");
          }
        }
        return result;
      }

      @Override
      public void write(JsonWriter out, T value) throws IOException {
        JsonObject node = delegate.toJsonTree(value).getAsJsonObject();
        JsonElement content = node.remove("contents");
        if (!Json.isNullOrMissing(content)) {
          node.add("content", content);
        }
        normalizeToolCalls(node, false);
        gson.toJson(node, out);
      }
    }.nullSafe();
  }

  private static void normalizeToolCalls(JsonObject node, boolean reading) throws IOException {
    JsonElement calls = node.get("tool_calls");
    if (Json.isNullOrMissing(calls)) {
      return;
    }
    if (!calls.isJsonArray()) {
      throw new JsonSyntaxException("tool_calls must be an array");
    }
    Iterator<JsonElement> iterator = calls.getAsJsonArray().iterator();
    while (iterator.hasNext()) {
      JsonObject call = object(iterator.next(), "tool call");
      if (Json.isNullOrMissing(call.get("type"))) {
        call.addProperty("type", "function");
      }
      JsonElement function = call.get("function");
      if (!Json.isNullOrMissing(function)) {
        object(function, "tool call function");
      }
      if (reading) {
        if (!"function".equals(string(call, "type"))) {
          iterator.remove();
          continue;
        }
        JsonElement index = call.get("index");
        if (index != null && index.isJsonPrimitive() && index.getAsJsonPrimitive().isNumber()) {
          call.addProperty("index", integer(index));
        } else {
          call.remove("index");
        }
      }
    }
  }

  private static int integer(JsonElement value) throws IOException {
    return ToNumberPolicy.LONG_OR_DOUBLE
        .readNumber(new JsonReader(new StringReader(value.toString())))
        .intValue();
  }

  private static JsonObject object(JsonElement value, String label) {
    if (!value.isJsonObject()) {
      throw new JsonSyntaxException(label + " must be a JSON object");
    }
    return value.getAsJsonObject();
  }

  private static String string(JsonObject node, String key) {
    JsonElement value = node.get(key);
    return Json.isNullOrMissing(value) ? null : value.getAsString();
  }
}
