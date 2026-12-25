// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.finetunes;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.finetunes.CompressTemplate;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList;
import com.alibaba.dashscope.types.finetunes.CompressTemplateList.CustomModel;

/**
 * Model compression (quantization): browse the template catalog, then the commented create -> wait
 * -> quantized_output -> deploy lifecycle. Quantization is Beijing-region only and the base model
 * must be a full-parameter fine-tune (LoRA / already-quantized models are rejected by the server).
 *
 * <p>The catalog section runs as-is. Uncomment the job section with a full-parameter fine-tuned
 * model of your own (see {@code FineTunesCreate}).
 */
public final class CompressJobLifecycle {

  public static void main(String[] args) throws Exception {
    try (DashScopeClient client = ExampleSupport.client()) {
      System.out.println("----- compress templates -----");
      CompressTemplateList catalog = client.fineTunes().compress().templates().list();
      for (CustomModel model : catalog.getCustomModels()) {
        for (CompressTemplate template : model.getTemplates()) {
          System.out.println(
              "model="
                  + model.getModel()
                  + ", template_id="
                  + template.getTemplateId()
                  + ", name="
                  + template.getTemplateName());
        }
      }

      // Create a compression job, wait for it, then deploy the quantized output:
      //
      // CompressJob job = client.fineTunes().compress().jobs().create(
      //     CompressJobCreateParams.builder()
      //         .model("your-full-parameter-finetuned-model")
      //         .templateId("template-id-from-above")
      //         .outputModelSuffix("int8")   // [a-z0-9]{1,8}
      //         .build());
      // CompressJob done = client.fineTunes().compress().jobs()
      //     .wait(job, Duration.ofHours(24), RequestOptions.NONE);
      // System.out.println("quantized model: " + done.getQuantizedOutput());
      // // Deploy it with client.deployments().create(... model(done.getQuantizedOutput()) ...).
      // // Logs while running: client.fineTunes().compress().jobs().logs(job.getJobId()).
    }
  }

  private CompressJobLifecycle() {}
}
