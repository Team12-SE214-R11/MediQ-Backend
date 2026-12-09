package com.mediq.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.SetBucketPolicyArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class MinioConfig {

	@Bean
	MinioClient minioClient(
			@Value("${minio.endpoint}") String endpoint,
			@Value("${minio.access-key}") String accessKey,
			@Value("${minio.secret-key}") String secretKey) {
		return MinioClient.builder()
				.endpoint(endpoint)
				.credentials(accessKey, secretKey)
				.build();
	}

	@Bean
	MinioBucketInitializer minioBucketInitializer(MinioClient minioClient) {
		return new MinioBucketInitializer(minioClient);
	}

	static class MinioBucketInitializer {

		private static final String PUBLIC_BUCKET = "mediq-public";
		private static final String PRIVATE_BUCKET = "mediq-private";
		private static final String AVATAR_READ_POLICY = """
				{
				  "Version": "2012-10-17",
				  "Statement": [
				    {
				      "Effect": "Allow",
				      "Principal": "*",
				      "Action": "s3:GetObject",
				      "Resource": "arn:aws:s3:::%s/avatars/*"
				    }
				  ]
				}
				""".formatted(PUBLIC_BUCKET);

		private final MinioClient minioClient;

		MinioBucketInitializer(MinioClient minioClient) {
			this.minioClient = minioClient;
		}

		@PostConstruct
		void initialize() throws MinioException {
			ensureBucketExists(PUBLIC_BUCKET);
			ensureBucketExists(PRIVATE_BUCKET);
			// Content is read through the media gateway, which checks the image lifecycle in PostgreSQL.
			minioClient.setBucketPolicy(SetBucketPolicyArgs.builder()
					.bucket(PUBLIC_BUCKET)
					.config(AVATAR_READ_POLICY)
					.build());
		}

		private void ensureBucketExists(String bucket) throws MinioException {
			if (minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
				return;
			}

			try {
				minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
			} catch (ErrorResponseException exception) {
				// Another instance may have created the bucket after the existence check.
				if (!"BucketAlreadyOwnedByYou".equals(exception.errorResponse().code())) {
					throw exception;
				}
			}
		}
	}
}
