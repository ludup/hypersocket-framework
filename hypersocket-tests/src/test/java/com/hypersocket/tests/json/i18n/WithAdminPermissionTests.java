package com.hypersocket.tests.json.i18n;

import java.io.IOException;

import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.util.EntityUtils;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.hypersocket.tests.AbstractServerTest;

public class WithAdminPermissionTests extends AbstractServerTest {

	@BeforeClass
	public static void logOn() throws Exception {
		logon("System", "admin", "Password123?");
	}

	@AfterClass
	public static void logOff() throws JsonParseException,
			JsonMappingException, IOException {
		logoff();
	}

	@Test
	public void tryWithAdminPermissioni18n() throws ClientProtocolException,
			IOException {
		doGet("/hypersocket/api/i18n");
	}

	@Test
	public void tryWithAdminPermissioni18nLocale()
			throws ClientProtocolException, IOException {
		doGet("/hypersocket/api/i18n/en");
	}

	@Test
	public void tryWithAdminPermissioni18nLocales()
			throws ClientProtocolException, IOException {
		doGet("/hypersocket/api/i18n/locales");
	}

	@Test
	public void tryWithAdminPermissionInvalidLocaleReturns404()
			throws Exception {
		CloseableHttpClient httpClient = HttpClients.createDefault();
		try {
			for (String locale : new String[] { ".msmtprc", ".esmtprc",
					"config.json", "bower.json", "foo" }) {
				HttpGet httpget = new HttpGet("http://localhost:"
						+ main.getServer().getActualHttpPort()
						+ "/hypersocket/api/i18n/" + locale);
				CloseableHttpResponse httpResponse = httpClient.execute(httpget);
				int status = httpResponse.getStatusLine().getStatusCode();
				String body = EntityUtils.toString(httpResponse.getEntity());
				httpResponse.close();
				if (status != 404) {
					throw new IllegalStateException(String.format(
							"Expected 404 for unsupported locale [%s] but got %d: %s",
							locale, status, body));
				}
			}
		} finally {
			httpClient.close();
		}
	}

	@Test
	public void tryWithAdminPermissionValidLocale()
			throws Exception {
		CloseableHttpClient httpClient = HttpClients.createDefault();
		try {
			HttpGet httpget = new HttpGet("http://localhost:"
					+ main.getServer().getActualHttpPort()
					+ "/hypersocket/api/i18n/nl-NL");
			int status = httpClient.execute(httpget, response -> response
					.getStatusLine().getStatusCode());
			if (status != 200) {
				throw new IllegalStateException(String.format(
						"Expected 200 for supported locale [nl-NL] but got %d",
						status));
			}
		} finally {
			httpClient.close();
		}
	}
}
