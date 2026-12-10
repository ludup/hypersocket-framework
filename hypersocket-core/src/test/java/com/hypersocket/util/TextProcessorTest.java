package com.hypersocket.util;

import java.io.File;
import java.io.IOException;

import org.junit.Assert;
import org.junit.Test;

import com.hypersocket.util.TextProcessor.Resolver;

public class TextProcessorTest extends AbstractTest {
	@Test
	public void testScript() {
		TextProcessor tp = new TextProcessor();
		tp.setEvaluateScripts(true);
		tp.addVariable("var1", "val1");
		String result = tp.process("This is a bit of script $(expr)'Some value ' + #attributes['var1']$(/expr)");
		Assert.assertEquals("This is a bit of script Some value val1", result);
		Assert.assertFalse("Script tag must be evaluated", result.contains("$(expr"));
	}

	@Test
	public void testScriptBindings() {
		TextProcessor tp = new TextProcessor();
		tp.setEvaluateScripts(true);
		tp.addBindings("bnd", "val1");
		String result = tp.process("This is a bit of script $(expr)'Some value ' + #bnd$(/expr)");
		Assert.assertEquals("This is a bit of script Some value val1", result);
		Assert.assertFalse("Script tag must be evaluated", result.contains("$(expr"));
	}

	@Test(expected = RuntimeException.class)
	public void testDangerousClasses() throws IOException {
		TextProcessor tp = new TextProcessor();
		tp.setCaptureScriptErrors(false);
		tp.setEvaluateScripts(true);
		File tf = File.createTempFile("tff", ".tmp");
		String processed = tp.process("$(expr)new java.io.File('" + tf.getPath() + "').lastModified()$(/expr)");
		Assert.assertFalse("Script tag must be evaluated", processed.contains("$(expr"));
		Assert.assertEquals(tf.lastModified(), Long.parseLong(processed));
	}

	@Test
	public void testVariables() {
		TextProcessor tp = new TextProcessor();
		tp.addVariable("var1", "val1");
		tp.addVariable("var2", "val2");
		tp.addVariable("var3", "val3");
		Assert.assertEquals("this is var1: val1  and this is var2: val2  and this is var3: val3",
				tp.process("this is var1: ${var1}  and this is var2: ${var2}  and this is var3: ${var3}"));
	}

	@Test
	public void testResolver() {
		TextProcessor tp = new TextProcessor();
		tp.addResolver(new Resolver() {
			@Override
			public String evaluate(String variable, TextProcessor processor) {
				return "val" + variable.substring(3);
			}
		});
		Assert.assertEquals("this is var1: val1  and this is var2: val2  and this is var3: val3",
				tp.process("this is var1: ${var1}  and this is var2: ${var2}  and this is var3: ${var3}"));
	}
}
