package it.pagopa.ecommerce.payment.methods.services

import io.quarkus.test.junit.QuarkusTest
import io.smallrye.mutiny.Uni
import it.pagopa.ecommerce.payment.methods.TestUtils
import it.pagopa.ecommerce.payment.methods.client.CreateTokenResponse
import it.pagopa.ecommerce.payment.methods.client.PaymentMethodsClient
import it.pagopa.ecommerce.payment.methods.domain.NpgSessionDocument
import it.pagopa.ecommerce.payment.methods.exception.JwtIssuerResponseException
import it.pagopa.ecommerce.payment.methods.exception.NoBundleFoundException
import it.pagopa.ecommerce.payment.methods.exception.NpgResponseException
import it.pagopa.ecommerce.payment.methods.exception.PaymentMethodNotFoundException
import it.pagopa.ecommerce.payment.methods.exception.PaymentMethodsClientException
import it.pagopa.ecommerce.payment.methods.exception.SessionAlreadyAssociatedToTransactionException
import it.pagopa.ecommerce.payment.methods.utils.BundleOptions
import it.pagopa.ecommerce.payment.methods.v1.server.model.PatchSessionRequest
import it.pagopa.ecommerce.payment.methods.v1.server.model.PaymentMethodResponse
import it.pagopa.ecommerce.payment.methods.v1.server.model.PaymentMethodsRequest
import it.pagopa.ecommerce.payment.methods.v1.server.model.PaymentMethodsResponse
import it.pagopa.generated.ecommerce.client.api.CalculatorApi
import it.pagopa.generated.ecommerce.client.api.PaymentMethodsApi
import it.pagopa.generated.ecommerce.client.model.BundleOptionDto
import it.pagopa.generated.ecommerce.client.model.PaymentMethodRequestDto
import it.pagopa.generated.ecommerce.client.model.PaymentMethodResponseDto
import it.pagopa.generated.ecommerce.client.model.PaymentMethodsItemDto
import it.pagopa.generated.ecommerce.client.model.PaymentMethodsResponseDto
import it.pagopa.generated.ecommerce.client.model.TransferDto
import it.pagopa.generated.npg.client.model.FieldDto
import it.pagopa.generated.npg.client.model.FieldsDto
import jakarta.ws.rs.core.Response
import java.net.URI
import java.time.LocalDate
import kotlin.test.assertTrue
import org.jboss.resteasy.reactive.ClientWebApplicationException
import org.jboss.resteasy.reactive.client.impl.ClientResponseImpl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.given
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@QuarkusTest
class PaymentMethodsClientTest {

    private val mockClient = Mockito.mock(PaymentMethodsClient::class.java)
    private val mockNpgClient =
        Mockito.mock(it.pagopa.ecommerce.payment.methods.client.NpgClientWrapper::class.java)
    private val mockJwtClient =
        Mockito.mock(it.pagopa.ecommerce.payment.methods.client.JwtTokenIssuerClient::class.java)
    private val mockNpgSessionsRedis =
        Mockito.mock(
            it.pagopa.ecommerce.payment.methods.infrastructure.NpgSessionsRedisWrapper::class.java
        )
    private val mockUniqueIdGenerator =
        Mockito.mock(it.pagopa.ecommerce.payment.methods.utils.UniqueIdGenerator::class.java)
    private val mockSessionUrlConfig =
        Mockito.mock(it.pagopa.ecommerce.payment.methods.config.SessionUrlConfig::class.java)
    private val service =
        PaymentMethodServiceImpl(
            mockClient,
            mockNpgClient,
            mockJwtClient,
            mockNpgSessionsRedis,
            mockUniqueIdGenerator,
            mockSessionUrlConfig,
            900,
        )

    private val mockApi = Mockito.mock(PaymentMethodsApi::class.java)
    private val calculatorMockApi = Mockito.mock(CalculatorApi::class.java)
    private val client = PaymentMethodsClient(mockApi, calculatorMockApi)

    @Test
    fun `should return response from PaymentMethodsApi get all methods`() {
        val requestDto =
            PaymentMethodRequestDto().apply {
                userTouchpoint = PaymentMethodRequestDto.UserTouchpointEnum.CHECKOUT
                userDevice = PaymentMethodRequestDto.UserDeviceEnum.WEB
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
            }

        val expectedResponse =
            PaymentMethodsResponseDto().apply {
                paymentMethods =
                    listOf(
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "card_visa"
                            name = mapOf("it" to "Carta Visa")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "CP"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.CARTE)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.CARTE)
                        }
                    )
            }

        whenever(mockApi.searchPaymentMethods(requestDto, "test-id"))
            .thenReturn(Uni.createFrom().item(expectedResponse))

        val response = client.searchPaymentMethods(requestDto, "test-id").await().indefinitely()

        assertEquals(1, response.paymentMethods?.size)
        assertEquals("card_visa", response.paymentMethods?.get(0)?.paymentMethodId)
        assertEquals("Carta Visa", response.paymentMethods?.get(0)?.name?.get("it"))
    }

    @Test
    fun `should return payment not found exception when payment method does not exist`() {
        val methodId = "test-id"
        val mockResponse = ClientResponseImpl()
        mockResponse.setStatus(Response.Status.NOT_FOUND.statusCode)

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().failure(ClientWebApplicationException(mockResponse)))

        assertThrows<PaymentMethodNotFoundException> {
            client.getPaymentMethod(methodId, "test-id", "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should return response from PaymentMethodsApi get method by id`() {
        val methodId = "test-id"
        val expectedResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "test-id"
                name = mapOf("it" to "Carta Visa")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                validityDateFrom = LocalDate.of(2025, 1, 1)
                group = "CP"
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                validityDateFrom = LocalDate.now()
                metadata = mapOf("test" to "test")
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
            }

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().item(expectedResponse))

        val response =
            client.getPaymentMethod(methodId, "test-id", "CHECKOUT").await().indefinitely()

        assertEquals("Carta Visa", response.name?.get("it"))
        assertEquals(methodId, response.paymentMethodId)
    }

    @Test
    fun `should handle failure from PaymentMethodsApi get all methods`() {
        val requestDto = PaymentMethodRequestDto()
        requestDto.userTouchpoint = PaymentMethodRequestDto.UserTouchpointEnum.CHECKOUT
        val simulatedError = RuntimeException("API failure")

        whenever(mockApi.searchPaymentMethods(requestDto, "test-id"))
            .thenReturn(Uni.createFrom().failure(simulatedError))

        val thrown =
            assertThrows<PaymentMethodsClientException> {
                client.searchPaymentMethods(requestDto, "test-id").await().indefinitely()
            }

        assertEquals(
            "Error during the call to PaymentMethodsApi.searchPaymentMethods",
            thrown.message,
        )
        assertEquals(simulatedError, thrown.cause)
    }

    @Test
    fun `should handle failure from PaymentMethodsApi get method by id`() {
        val methodId = "test-id"
        val simulatedError = RuntimeException("API failure")

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().failure(simulatedError))

        val thrown =
            assertThrows<PaymentMethodsClientException> {
                client.getPaymentMethod(methodId, "test-id", "CHECKOUT").await().indefinitely()
            }

        assertEquals("Error during the call to PaymentMethodsApi.getPaymentMethod", thrown.message)
        assertEquals(simulatedError, thrown.cause)
    }

    @Test
    fun `should delegate searchPaymentMethods to client`() {
        val expectedResponse = PaymentMethodsResponse()
        val expectedResponseDto = PaymentMethodsResponseDto()

        whenever(mockClient.searchPaymentMethods(anyOrNull(), anyOrNull()))
            .thenReturn(Uni.createFrom().item(expectedResponseDto))

        val result =
            service
                .searchPaymentMethods(TestUtils.buildDefaultMockRequest(), "test-id")
                .toCompletableFuture()
                .get()

        assertEquals(expectedResponse, result)
    }

    @Test
    fun `should skip touchpoint check when xClientId is null`() {
        val methodId = "test-id"
        val expectedResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "test-id"
                name = mapOf("it" to "Carta Visa")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                validityDateFrom = LocalDate.of(2025, 1, 1)
                group = "CP"
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                validityDateFrom = LocalDate.now()
                metadata = mapOf("test" to "test")
            }

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().item(expectedResponse))

        val response = client.getPaymentMethod(methodId, "test-id", null).await().indefinitely()

        assertEquals("Carta Visa", response.name?.get("it"))
        assertEquals(methodId, response.paymentMethodId)
    }

    @Test
    fun `should return PaymentNotFoundException if retrieved method is not for the provided user touchpoint`() {
        val methodId = "test-id"
        val expectedResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "test-id"
                name = mapOf("it" to "Carta Visa")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                validityDateFrom = LocalDate.of(2025, 1, 1)
                group = "CP"
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                validityDateFrom = LocalDate.now()
                metadata = mapOf("test" to "test")
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
            }

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().item { expectedResponse })

        assertThrows<PaymentMethodNotFoundException> {
            client.getPaymentMethod(methodId, "test-id", "IO").await().indefinitely()
        }
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when xClientId is an invalid enum value`() {
        val methodId = "test-id"
        val expectedResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "test-id"
                name = mapOf("it" to "Carta Visa")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                validityDateFrom = LocalDate.of(2025, 1, 1)
                group = "CP"
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                validityDateFrom = LocalDate.now()
                metadata = mapOf("test" to "test")
            }

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().item(expectedResponse))

        assertThrows<PaymentMethodNotFoundException> {
            client.getPaymentMethod(methodId, "test-id", "INVALID_CLIENT_ID").await().indefinitely()
        }
    }

    @Test
    fun `should accept request without any info about language, sortOrder, sortKey and priority groups`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request without any info about sortOrder, sortKey and priority groups`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request without any info about sortOrder and priority groups`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
                sortBy = PaymentMethodsRequest.SortByEnum.DESCRIPTION
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request without any info priority groups`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
                sortBy = PaymentMethodsRequest.SortByEnum.DESCRIPTION
                sortOrder = PaymentMethodsRequest.SortOrderEnum.ASC
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request with info priority groups as empty list`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
                sortBy = PaymentMethodsRequest.SortByEnum.DESCRIPTION
                sortOrder = PaymentMethodsRequest.SortOrderEnum.ASC
                priorityGroups = listOf()
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request with complete info about priority group as one element list`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
                sortBy = PaymentMethodsRequest.SortByEnum.DESCRIPTION
                sortOrder = PaymentMethodsRequest.SortOrderEnum.ASC
                priorityGroups = listOf(PaymentMethodsRequest.PriorityGroupsEnum.CP)
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should accept request with complete info about priority group as more element list`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
                language = PaymentMethodsRequest.LanguageEnum.IT
                sortBy = PaymentMethodsRequest.SortByEnum.DESCRIPTION
                sortOrder = PaymentMethodsRequest.SortOrderEnum.ASC
                priorityGroups =
                    listOf(
                        PaymentMethodsRequest.PriorityGroupsEnum.CP,
                        PaymentMethodsRequest.PriorityGroupsEnum.PPAL,
                    )
            }

        assertDoesNotThrow { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should not accept request with empty body`() {
        val requestDto = PaymentMethodsRequest()

        assertThrows<NullPointerException> { service.searchPaymentMethods(requestDto, "test-id") }
    }

    @Test
    fun `should remap method management for cards method for old IO app device (null deviceVersion field)`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = null
            }

        val mockedResponse =
            PaymentMethodsResponseDto().apply {
                paymentMethods =
                    listOf(
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "card"
                            name = mapOf("it" to "Carta")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "CP"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.CARTE)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "paypal"
                            name = mapOf("it" to "paypal")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "PPAL"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.APP)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                    )
            }

        given(mockClient.searchPaymentMethods(anyOrNull(), anyOrNull()))
            .willReturn(Uni.createFrom().item(mockedResponse))

        val response =
            service.searchPaymentMethods(requestDto, "test-id").toCompletableFuture().get()

        assertEquals(2, response.paymentMethods?.size)
        val cardPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "CP" }
        val paypalPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "PPAL" }
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE_ONLY,
            cardPaymentMethod.methodManagement,
        )
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE,
            paypalPaymentMethod.methodManagement,
        )
    }

    @Test
    fun `should not remap method management for cards method for new IO app device (valued device version field)`() {
        val requestDto =
            PaymentMethodsRequest().apply {
                userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.IO
                userDevice = PaymentMethodsRequest.UserDeviceEnum.ANDROID
                totalAmount = 2500
                allCCp = true
                targetKey = "TAX_2025_RENDE"
                deviceVersion = "0.0.0"
            }

        val mockedResponse =
            PaymentMethodsResponseDto().apply {
                paymentMethods =
                    listOf(
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "card"
                            name = mapOf("it" to "Carta")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "CP"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.CARTE)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "paypal"
                            name = mapOf("it" to "paypal")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "PPAL"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.APP)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                    )
            }

        given(mockClient.searchPaymentMethods(anyOrNull(), anyOrNull()))
            .willReturn(Uni.createFrom().item(mockedResponse))

        val response =
            service.searchPaymentMethods(requestDto, "test-id").toCompletableFuture().get()

        assertEquals(2, response.paymentMethods?.size)
        val cardPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "CP" }
        val paypalPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "PPAL" }
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE,
            cardPaymentMethod.methodManagement,
        )
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE,
            paypalPaymentMethod.methodManagement,
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["0.0.0"])
    @NullSource
    fun `should skip method management remapping for device other than IO app ignoring device version field`(
        deviceVersion: String?
    ) {
        val requestDto =
            PaymentMethodsRequest().apply {
                this.userTouchpoint = PaymentMethodsRequest.UserTouchpointEnum.CHECKOUT
                this.userDevice = PaymentMethodsRequest.UserDeviceEnum.WEB
                this.totalAmount = 2500
                this.allCCp = true
                this.targetKey = "TAX_2025_RENDE"
                this.deviceVersion = deviceVersion
            }

        val mockedResponse =
            PaymentMethodsResponseDto().apply {
                paymentMethods =
                    listOf(
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "card"
                            name = mapOf("it" to "Carta")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "CP"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.CARTE)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                        PaymentMethodsItemDto().apply {
                            paymentMethodId = "paypal"
                            name = mapOf("it" to "paypal")
                            status = PaymentMethodsItemDto.StatusEnum.ENABLED
                            validityDateFrom = LocalDate.of(2025, 1, 1)
                            group = "PPAL"
                            paymentMethodTypes =
                                listOf(PaymentMethodsItemDto.PaymentMethodTypesEnum.APP)
                            methodManagement =
                                PaymentMethodsItemDto.MethodManagementEnum.ONBOARDABLE
                            validityDateFrom = LocalDate.now()
                            disabledReason = null
                            metadata = mapOf("test" to "test")
                        },
                    )
            }

        given(mockClient.searchPaymentMethods(anyOrNull(), anyOrNull()))
            .willReturn(Uni.createFrom().item(mockedResponse))

        val response =
            service.searchPaymentMethods(requestDto, "test-id").toCompletableFuture().get()

        assertEquals(2, response.paymentMethods?.size)
        val cardPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "CP" }
        val paypalPaymentMethod = response.paymentMethods.first { it.paymentTypeCode == "PPAL" }
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE,
            cardPaymentMethod.methodManagement,
        )
        assertEquals(
            PaymentMethodResponse.MethodManagementEnum.ONBOARDABLE,
            paypalPaymentMethod.methodManagement,
        )
    }

    @Test
    fun `should delegate calculateFees to client`() {
        val expectedResponseDto = TestUtils.buildCalculateFeeResponse()

        whenever(
                mockClient.calculateFees(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(Uni.createFrom().item(expectedResponseDto))

        val result =
            service
                .calculateFees(
                    "test-id",
                    TestUtils.buildCalculateFeeRequest(),
                    "req-id",
                    "CHECKOUT",
                    "IT",
                    Int.MAX_VALUE,
                )
                .toCompletableFuture()
                .get()

        assertEquals(expectedResponseDto, result)
    }

    @Test
    fun `should propagate exception from client on calculateFees`() {
        val expectedException = PaymentMethodsClientException("error")

        whenever(
                mockClient.calculateFees(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(Uni.createFrom().failure(expectedException))

        assertThrows<Exception> {
            service
                .calculateFees(
                    "test-id",
                    TestUtils.buildCalculateFeeRequest(),
                    "req-id",
                    "CHECKOUT",
                    "IT",
                    Int.MAX_VALUE,
                )
                .toCompletableFuture()
                .get()
        }
    }

    @Test
    fun `should pass INT_MAX_VALUE as maxOccurrences to client`() {
        val captor = argumentCaptor<Int>()
        val expectedResponseDto = TestUtils.buildCalculateFeeResponse()

        whenever(
                mockClient.calculateFees(
                    anyOrNull(),
                    anyOrNull(),
                    captor.capture(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(Uni.createFrom().item(expectedResponseDto))

        service
            .calculateFees(
                "test-id",
                TestUtils.buildCalculateFeeRequest(),
                "req-id",
                "CHECKOUT",
                "IT",
                Int.MAX_VALUE,
            )
            .toCompletableFuture()
            .get()

        assertEquals(Int.MAX_VALUE, captor.firstValue)
    }

    @Test
    fun `should throw NoBundleFoundException when no bundles are returned`() {
        val methodId = "test-id"

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(
                Uni.createFrom().item {
                    PaymentMethodResponseDto().apply {
                        paymentMethodId = methodId
                        userTouchpoint =
                            listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                        status = PaymentMethodResponseDto.StatusEnum.ENABLED
                        group = "CP"
                    }
                }
            )

        whenever(
                calculatorMockApi.getFeesMulti(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(
                Uni.createFrom().item { BundleOptionDto().apply { bundleOptions = emptyList() } }
            )

        assertThrows<NoBundleFoundException> {
            client
                .calculateFees(
                    methodId,
                    TestUtils.buildCalculateFeeRequest(),
                    10,
                    "test-id",
                    "CHECKOUT",
                    "IT",
                )
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should remove duplicate psp bundles and return response`() {
        val methodId = "test-id"
        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(
                Uni.createFrom().item {
                    PaymentMethodResponseDto().apply {
                        paymentMethodId = methodId
                        userTouchpoint =
                            listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                        status = PaymentMethodResponseDto.StatusEnum.ENABLED
                        group = "CP"
                        name = mapOf("IT" to "Carte")
                        description = mapOf("IT" to "Descrizione")
                        paymentMethodAsset = "asset"
                        paymentMethodsBrandAssets = mapOf("brand" to "asset")
                    }
                }
            )

        whenever(
                calculatorMockApi.getFeesMulti(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(
                Uni.createFrom().item {
                    BundleOptionDto().apply {
                        bundleOptions =
                            listOf(
                                TransferDto().apply {
                                    idPsp = "psp-1"
                                    taxPayerFee = 100L
                                    bundleName = "bundle"
                                    abi = "abi"
                                    idBundle = "bundle-id"
                                    idChannel = "channel"
                                    idBrokerPsp = "broker"
                                    onUs = false
                                    touchpoint = "CHECKOUT"
                                    pspBusinessName = "PSP Name"
                                },
                                TransferDto().apply {
                                    idPsp = "psp-1"
                                    taxPayerFee = 100L
                                    bundleName = "bundle"
                                    abi = "abi"
                                    idBundle = "bundle-id"
                                    idChannel = "channel"
                                    idBrokerPsp = "broker"
                                    onUs = false
                                    touchpoint = "CHECKOUT"
                                    pspBusinessName = "PSP Name"
                                },
                                TransferDto().apply {
                                    idPsp = "psp-2"
                                    taxPayerFee = 100L
                                    bundleName = "bundle"
                                    abi = "abi"
                                    idBundle = "bundle-id"
                                    idChannel = "channel"
                                    idBrokerPsp = "broker"
                                    onUs = false
                                    touchpoint = "CHECKOUT"
                                    pspBusinessName = "PSP Name"
                                },
                            )
                    }
                }
            )
        val response =
            client
                .calculateFees(
                    methodId,
                    TestUtils.buildCalculateFeeRequest(),
                    10,
                    "test-id",
                    "CHECKOUT",
                    "IT",
                )
                .await()
                .indefinitely()

        assertNotNull(response)
        assertEquals(2, response.bundles?.size)
        assertEquals("CP", response.paymentTypeCode)
        response.bundles?.forEach { assertEquals("CP", it.paymentMethod) }
    }

    /**
     * [group] defaults to a payment type code that is NOT mapped to a payment method name, so that
     * the name falls back to the localized one (see PaymentMethodNames).
     */
    private fun calculateFeesWithLocalizedMaps(
        names: Map<String, String>?,
        descriptions: Map<String, String>?,
        language: String,
        paymentGroup: String? = "UNMAPPED_GROUP",
    ): it.pagopa.ecommerce.payment.methods.v1.server.model.CalculateFeeResponse {
        val methodId = "test-id"
        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(
                Uni.createFrom().item {
                    PaymentMethodResponseDto().apply {
                        paymentMethodId = methodId
                        userTouchpoint =
                            listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                        status = PaymentMethodResponseDto.StatusEnum.ENABLED
                        group = paymentGroup
                        name = names
                        description = descriptions
                    }
                }
            )
        whenever(
                calculatorMockApi.getFeesMulti(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(
                Uni.createFrom().item {
                    BundleOptionDto().apply {
                        bundleOptions =
                            listOf(
                                TransferDto().apply {
                                    idPsp = "psp-1"
                                    taxPayerFee = 100L
                                    bundleName = "bundle"
                                    abi = "abi"
                                    idBundle = "bundle-id"
                                    idChannel = "channel"
                                    idBrokerPsp = "broker"
                                    onUs = false
                                    touchpoint = "CHECKOUT"
                                    pspBusinessName = "PSP Name"
                                }
                            )
                    }
                }
            )
        return client
            .calculateFees(
                methodId,
                TestUtils.buildCalculateFeeRequest(),
                10,
                "test-id",
                "CHECKOUT",
                language,
            )
            .await()
            .indefinitely()
    }

    @Test
    fun `should resolve payment method name from the payment type code ignoring the localized name`() {
        val response =
            calculateFeesWithLocalizedMaps(
                mapOf("IT" to "Carte", "EN" to "Cards"),
                mapOf("IT" to "Descrizione", "EN" to "Description"),
                "IT",
                paymentGroup = "CP",
            )

        assertEquals("CARDS", response.paymentMethodName)
        assertEquals("CP", response.paymentTypeCode)
        // the description is still localized
        assertEquals("Descrizione", response.paymentMethodDescription)
    }

    @Test
    fun `should fall back to the localized name when the payment type code is null`() {
        val response =
            calculateFeesWithLocalizedMaps(
                mapOf("IT" to "Carte", "EN" to "Cards"),
                mapOf("IT" to "Descrizione", "EN" to "Description"),
                "EN",
                paymentGroup = null,
            )

        assertEquals("Cards", response.paymentMethodName)
    }

    @Test
    fun `should return name and description in the requested language`() {
        val response =
            calculateFeesWithLocalizedMaps(
                mapOf("IT" to "Carte", "EN" to "Cards"),
                mapOf("IT" to "Descrizione", "EN" to "Description"),
                "EN",
            )

        assertEquals("Cards", response.paymentMethodName)
        assertEquals("Description", response.paymentMethodDescription)
    }

    @Test
    fun `should fall back to IT name and description when requested language is missing`() {
        val response =
            calculateFeesWithLocalizedMaps(
                mapOf("IT" to "Carte", "EN" to "Cards"),
                mapOf("IT" to "Descrizione", "EN" to "Description"),
                "FR",
            )

        assertEquals("Carte", response.paymentMethodName)
        assertEquals("Descrizione", response.paymentMethodDescription)
    }

    @Test
    fun `should fall back to first available name and description when IT is missing`() {
        val response =
            calculateFeesWithLocalizedMaps(
                mapOf("EN" to "Cards"),
                mapOf("EN" to "Description"),
                "FR",
            )

        assertEquals("Cards", response.paymentMethodName)
        assertEquals("Description", response.paymentMethodDescription)
    }

    @Test
    fun `should return null name and description when localized maps are null`() {
        val response = calculateFeesWithLocalizedMaps(null, null, "IT")

        assertEquals(null, response.paymentMethodName)
        assertEquals(null, response.paymentMethodDescription)
    }

    @Test
    fun `should return null name and description when localized maps are empty`() {
        val response = calculateFeesWithLocalizedMaps(emptyMap(), emptyMap(), "IT")

        assertEquals(null, response.paymentMethodName)
        assertEquals(null, response.paymentMethodDescription)
    }

    @Test
    fun `should throw NoBundleFoundException with cause when no bundles are returned`() {
        val methodId = "test-id"
        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(
                Uni.createFrom().item {
                    PaymentMethodResponseDto().apply {
                        paymentMethodId = methodId
                        userTouchpoint =
                            listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                        status = PaymentMethodResponseDto.StatusEnum.ENABLED
                        group = "CP"
                    }
                }
            )

        whenever(
                calculatorMockApi.getFeesMulti(
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                    anyOrNull(),
                )
            )
            .thenReturn(
                Uni.createFrom().item { BundleOptionDto().apply { bundleOptions = emptyList() } }
            )

        val thrown =
            assertThrows<NoBundleFoundException> {
                client
                    .calculateFees(
                        methodId,
                        TestUtils.buildCalculateFeeRequest(),
                        10,
                        "test-id",
                        "CHECKOUT",
                        "IT",
                    )
                    .await()
                    .indefinitely()
            }
        assertNotNull(thrown.message)
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when getPaymentMethod returns 404 during calculateFees`() {
        val methodId = "test-id"
        val mockResponse = ClientResponseImpl()
        mockResponse.setStatus(Response.Status.NOT_FOUND.statusCode)

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().failure(ClientWebApplicationException(mockResponse)))

        assertThrows<PaymentMethodNotFoundException> {
            client
                .calculateFees(
                    methodId,
                    TestUtils.buildCalculateFeeRequest(),
                    10,
                    "test-id",
                    "CHECKOUT",
                    "IT",
                )
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw PaymentMethodsClientException when getPaymentMethod fails during calculateFees`() {
        val methodId = "test-id"

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(Uni.createFrom().failure(RuntimeException("generic error")))

        assertThrows<PaymentMethodsClientException> {
            client
                .calculateFees(
                    methodId,
                    TestUtils.buildCalculateFeeRequest(),
                    10,
                    "test-id",
                    "CHECKOUT",
                    "IT",
                )
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when payment method does not support client id during calculateFees`() {
        val methodId = "test-id"

        whenever(mockApi.getPaymentMethod(methodId, "test-id"))
            .thenReturn(
                Uni.createFrom().item {
                    PaymentMethodResponseDto().apply {
                        paymentMethodId = methodId
                        userTouchpoint =
                            listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                        status = PaymentMethodResponseDto.StatusEnum.ENABLED
                        group = "CP"
                        name = mapOf("IT" to "Carte")
                        description = mapOf("IT" to "Descrizione")
                        paymentMethodAsset = "asset"
                        paymentMethodsBrandAssets = mapOf("brand" to "asset")
                    }
                }
            )

        assertThrows<PaymentMethodNotFoundException> {
            client
                .calculateFees(
                    methodId,
                    TestUtils.buildCalculateFeeRequest(),
                    10,
                    "test-id",
                    "IO",
                    "IT",
                )
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should return empty list when bundleOptions is null`() {
        val bundle = BundleOptionDto()
        bundle.bundleOptions = null

        val result = BundleOptions.removeDuplicatePsp(bundle)

        assertTrue(result.bundleOptions!!.isEmpty())
    }

    @Test
    fun `should create NoBundleFoundException with cause`() {
        val cause = RuntimeException("original cause")
        val exception = NoBundleFoundException("test message", cause)

        assertEquals("test message", exception.message)
        assertEquals(cause, exception.cause)
    }

    // --- createSession helper methods ---

    private val testOrderId = "E1234567890123ab"

    private fun buildAfmPaymentMethodResponse(
        name: String = "CARDS",
        touchpoint: PaymentMethodResponseDto.UserTouchpointEnum =
            PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT,
    ): PaymentMethodResponseDto {
        return PaymentMethodResponseDto().apply {
            paymentMethodId = "pm-001"
            this.name = mapOf("it" to name)
            status = PaymentMethodResponseDto.StatusEnum.ENABLED
            group = "CP"
            methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
            paymentMethodAsset = "asset.png"
            userTouchpoint = listOf(touchpoint)
            paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
            validityDateFrom = LocalDate.now()
        }
    }

    private fun buildNpgFieldsDto(): FieldsDto {
        return FieldsDto().apply {
            sessionId = "npg-session-123"
            securityToken = "npg-sec-token"
            fields =
                listOf(
                    FieldDto().apply {
                        id = "cardholderName"
                        type = "text"
                        propertyClass = "cardData"
                        src = "https://fe.npg.it/field.html?id=CARDHOLDER_NAME"
                    },
                    FieldDto().apply {
                        id = "cardNumber"
                        type = "text"
                        propertyClass = "cardData"
                        src = "https://fe.npg.it/field.html?id=CARD_NUMBER"
                    },
                )
        }
    }

    private fun setupCreateSessionMocks(
        clientId: String = "CHECKOUT",
        touchpoint: PaymentMethodResponseDto.UserTouchpointEnum =
            PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT,
    ) {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(
                Uni.createFrom().item(buildAfmPaymentMethodResponse(touchpoint = touchpoint))
            )

        whenever(mockUniqueIdGenerator.generateUniqueId())
            .thenReturn(Uni.createFrom().item(testOrderId))

        whenever(mockJwtClient.createJWTToken(any()))
            .thenReturn(Uni.createFrom().item(CreateTokenResponse(token = "jwt-token")))

        whenever(mockSessionUrlConfig.basePath())
            .thenReturn(URI.create("https://checkout.pagopa.it"))
        whenever(mockSessionUrlConfig.ioBasePath()).thenReturn(URI.create("https://io.pagopa.it"))
        whenever(mockSessionUrlConfig.outcomeSuffix()).thenReturn("/esito")
        whenever(mockSessionUrlConfig.cancelSuffix()).thenReturn("/annulla")
        whenever(mockSessionUrlConfig.notificationUrl())
            .thenReturn(
                "https://api.pagopa.it/sessions/{orderId}/outcomes?sessionToken={sessionToken}"
            )

        whenever(mockNpgClient.buildForm(any()))
            .thenReturn(Uni.createFrom().item(buildNpgFieldsDto()))

        whenever(mockNpgSessionsRedis.save(any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        NpgSessionDocument(testOrderId, "corr", "npg-session-123", "npg-sec-token")
                    )
            )
    }

    // --- createSession tests ---

    @Test
    fun `should create session for valid payment method`() {
        setupCreateSessionMocks()

        val result =
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()

        assertEquals(testOrderId, result.orderId)
        assertNotNull(result.correlationId)
        assertEquals("CARDS", result.paymentMethodData.paymentMethod)
        assertEquals(2, result.paymentMethodData.form.size)
        assertEquals("cardholderName", result.paymentMethodData.form[0].id)
        assertEquals("cardNumber", result.paymentMethodData.form[1].id)

        verify(mockClient).getPaymentMethod(any(), any(), any())
        verify(mockUniqueIdGenerator).generateUniqueId()
        verify(mockJwtClient).createJWTToken(any())
        verify(mockNpgClient).buildForm(any())
        verify(mockNpgSessionsRedis).save(any())
    }

    @Test
    fun `should create session for IO client using io base path`() {
        setupCreateSessionMocks(
            clientId = "IO",
            touchpoint = PaymentMethodResponseDto.UserTouchpointEnum.IO,
        )

        val result =
            service.createSessionForPaymentMethod("pm-001", null, "IO").await().indefinitely()

        assertNotNull(result)
        assertEquals(testOrderId, result.orderId)

        // Verify that ioBasePath was used (not basePath)
        verify(mockSessionUrlConfig).ioBasePath()
    }

    @Test
    fun `should create session for CHECKOUT client using checkout base path`() {
        setupCreateSessionMocks()

        service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()

        verify(mockSessionUrlConfig).basePath()
    }

    @Test
    fun `should fail with JwtIssuerResponseException when JWT creation fails`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))

        whenever(mockUniqueIdGenerator.generateUniqueId())
            .thenReturn(Uni.createFrom().item(testOrderId))

        whenever(mockJwtClient.createJWTToken(any()))
            .thenReturn(
                Uni.createFrom()
                    .failure(
                        JwtIssuerResponseException(
                            "error jwtIssuer",
                            RuntimeException("conn error"),
                        )
                    )
            )

        assertThrows<JwtIssuerResponseException> {
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()
        }

        verify(mockNpgClient, times(0)).buildForm(any())
        verify(mockNpgSessionsRedis, times(0)).save(any())
    }

    @Test
    fun `should fail with PaymentMethodNotFoundException when payment method does not exist`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(
                Uni.createFrom().failure(PaymentMethodNotFoundException("Payment method not found"))
            )

        assertThrows<PaymentMethodNotFoundException> {
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()
        }

        verify(mockUniqueIdGenerator, times(0)).generateUniqueId()
        verify(mockJwtClient, times(0)).createJWTToken(any())
    }

    @Test
    fun `should save session to Redis with correct data`() {
        setupCreateSessionMocks()

        service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()

        verify(mockNpgSessionsRedis)
            .save(
                org.mockito.kotlin.argThat {
                    this.orderId == testOrderId &&
                        this.sessionId == "npg-session-123" &&
                        this.securityToken == "npg-sec-token"
                }
            )
    }

    @Test
    fun `should pass language to NPG buildForm`() {
        setupCreateSessionMocks()

        service.createSessionForPaymentMethod("pm-001", "it", "CHECKOUT").await().indefinitely()

        verify(mockNpgClient).buildForm(org.mockito.kotlin.argThat { this.language == "it" })
    }

    @Test
    fun `should pass correct claims to JWT token creation`() {
        setupCreateSessionMocks()

        service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()

        verify(mockJwtClient)
            .createJWTToken(
                org.mockito.kotlin.argThat {
                    this.privateClaims["orderId"] == testOrderId &&
                        this.privateClaims["paymentMethodId"] == "pm-001" &&
                        this.audience == "npg" &&
                        this.duration == 900
                }
            )
    }

    @Test
    fun `should handle null group in payment method response`() {
        val pmResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "pm-001"
                name = mapOf("it" to "CARDS")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                group = null
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                paymentMethodAsset = "asset.png"
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                validityDateFrom = LocalDate.now()
            }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(pmResponse))

        assertThrows<IllegalArgumentException> {
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should handle invalid group in payment method response`() {
        val pmResponse =
            PaymentMethodResponseDto().apply {
                paymentMethodId = "pm-001"
                name = mapOf("it" to "CARDS")
                status = PaymentMethodResponseDto.StatusEnum.ENABLED
                group = "UNKNOWN"
                methodManagement = PaymentMethodResponseDto.MethodManagementEnum.ONBOARDABLE
                paymentMethodAsset = "asset.png"
                userTouchpoint = listOf(PaymentMethodResponseDto.UserTouchpointEnum.CHECKOUT)
                paymentMethodTypes = listOf(PaymentMethodResponseDto.PaymentMethodTypesEnum.CARTE)
                validityDateFrom = LocalDate.now()
            }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(pmResponse))

        assertThrows<IllegalArgumentException> {
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should handle field with null src`() {
        setupCreateSessionMocks()

        // Override NPG response with a field that has null src
        whenever(mockNpgClient.buildForm(any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        FieldsDto().apply {
                            sessionId = "npg-session-123"
                            securityToken = "npg-sec-token"
                            fields =
                                listOf(
                                    FieldDto().apply {
                                        id = "cardholderName"
                                        type = "text"
                                        propertyClass = "cardData"
                                        src = null
                                    }
                                )
                        }
                    )
            )

        val result =
            service.createSessionForPaymentMethod("pm-001", null, "CHECKOUT").await().indefinitely()

        assertEquals(1, result.paymentMethodData.form.size)
        assertEquals(null, result.paymentMethodData.form[0].src)
    }

    // --- getCardDataInformation tests ---

    private val testSessionDocument =
        NpgSessionDocument(
            orderId = testOrderId,
            correlationId = "550e8400-e29b-41d4-a716-446655440000",
            sessionId = "npg-session-123",
            securityToken = "npg-sec-token",
        )

    @Test
    fun `should return card data from cache when cardData is present`() {
        val sessionWithCardData =
            testSessionDocument.copy(
                cardData =
                    it.pagopa.ecommerce.payment.methods.domain.CardDataDocument(
                        bin = "123456",
                        lastFourDigits = "7890",
                        expiringDate = "1225",
                        circuit = "VISA",
                    )
            )

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(sessionWithCardData))

        val result =
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()

        assertEquals("npg-session-123", result.sessionId)
        assertEquals("123456", result.bin)
        assertEquals("7890", result.lastFourDigits)
        assertEquals("1225", result.expiringDate)
        assertEquals("VISA", result.brand)

        // Should NOT call NPG since data is cached
        verify(mockNpgClient, times(0)).getCardData(any(), any())
    }

    @Test
    fun `should call NPG and cache result when cardData is not present`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))
        whenever(mockNpgClient.getCardData(any(), any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.generated.npg.client.model.CardDataResponseDto().apply {
                            bin = "654321"
                            lastFourDigits = "4321"
                            expiringDate = "0627"
                            circuit = "MC"
                        }
                    )
            )
        whenever(mockNpgSessionsRedis.save(any()))
            .thenReturn(Uni.createFrom().item(testSessionDocument))

        val result =
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()

        assertEquals("npg-session-123", result.sessionId)
        assertEquals("654321", result.bin)
        assertEquals("4321", result.lastFourDigits)
        assertEquals("0627", result.expiringDate)
        assertEquals("MC", result.brand)

        // Should call NPG and save to Redis
        verify(mockNpgClient).getCardData(any(), org.mockito.kotlin.eq("npg-session-123"))
        verify(mockNpgSessionsRedis).save(any())
    }

    @Test
    fun `should throw OrderIdNotFoundException when session not found in Redis`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId)).thenReturn(Uni.createFrom().nullItem())

        assertThrows<it.pagopa.ecommerce.payment.methods.exception.OrderIdNotFoundException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when payment method does not exist for getCardData`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(
                Uni.createFrom().failure(PaymentMethodNotFoundException("Payment method not found"))
            )

        assertThrows<PaymentMethodNotFoundException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }

        verify(mockNpgSessionsRedis, times(0)).findById(any())
    }

    @Test
    fun `should throw NpgResponseException when NPG returns card data with missing bin`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))
        whenever(mockNpgClient.getCardData(any(), any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.generated.npg.client.model.CardDataResponseDto().apply {
                            bin = null
                            lastFourDigits = "4321"
                            expiringDate = "0627"
                            circuit = "MC"
                        }
                    )
            )

        assertThrows<NpgResponseException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }

        verify(mockNpgSessionsRedis, times(0)).save(any())
    }

    @Test
    fun `should throw NpgResponseException when NPG returns card data with missing lastFourDigits`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))
        whenever(mockNpgClient.getCardData(any(), any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.generated.npg.client.model.CardDataResponseDto().apply {
                            bin = "654321"
                            lastFourDigits = "   " // Test isBlank()
                            expiringDate = "0627"
                            circuit = "MC"
                        }
                    )
            )

        assertThrows<NpgResponseException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should throw NpgResponseException when NPG returns card data with missing expiringDate`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))
        whenever(mockNpgClient.getCardData(any(), any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.generated.npg.client.model.CardDataResponseDto().apply {
                            bin = "654321"
                            lastFourDigits = "4321"
                            expiringDate = null
                            circuit = "MC"
                        }
                    )
            )

        assertThrows<NpgResponseException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }
    }

    @Test
    fun `should throw NpgResponseException when NPG returns card data with missing circuit`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))
        whenever(mockNpgClient.getCardData(any(), any()))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.generated.npg.client.model.CardDataResponseDto().apply {
                            bin = "654321"
                            lastFourDigits = "4321"
                            expiringDate = "0627"
                            circuit = "" // Test isEmpty()
                        }
                    )
            )

        assertThrows<NpgResponseException> {
            service.getCardDataInformation("pm-001", testOrderId, "CHECKOUT").await().indefinitely()
        }
    }

    // --- updateSession tests ---

    @Test
    fun `should complete successfully when associateTransaction returns OK`() {
        val patchRequest = PatchSessionRequest().apply { transactionId = "tx-001" }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))

        whenever(mockNpgSessionsRedis.associateTransaction(any(), eq("tx-001")))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.ecommerce.payment.methods.infrastructure.NpgSessionsRedisWrapper
                            .AssociateResult(
                                it.pagopa.ecommerce.payment.methods.infrastructure
                                    .NpgSessionsRedisWrapper
                                    .AssociateOutcome
                                    .OK,
                                null,
                            )
                    )
            )

        assertDoesNotThrow {
            service
                .updateSession("pm-001", testOrderId, patchRequest, "CHECKOUT")
                .await()
                .indefinitely()
        }

        verify(mockNpgSessionsRedis).associateTransaction(any(), eq("tx-001"))
    }

    @Test
    fun `should throw SessionAlreadyAssociatedToTransactionException when associateTransaction returns CONFLICT`() {
        val patchRequest = PatchSessionRequest().apply { transactionId = "tx-new" }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))

        whenever(mockNpgSessionsRedis.associateTransaction(any(), eq("tx-new")))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.ecommerce.payment.methods.infrastructure.NpgSessionsRedisWrapper
                            .AssociateResult(
                                it.pagopa.ecommerce.payment.methods.infrastructure
                                    .NpgSessionsRedisWrapper
                                    .AssociateOutcome
                                    .CONFLICT,
                                "tx-old",
                            )
                    )
            )

        assertThrows<SessionAlreadyAssociatedToTransactionException> {
            service
                .updateSession("pm-001", testOrderId, patchRequest, "CHECKOUT")
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw OrderIdNotFoundException when associateTransaction returns NOT_FOUND (edge case)`() {
        val patchRequest = PatchSessionRequest().apply { transactionId = "tx-001" }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))

        // Redis returns NOT_FOUND if the key expired between findById and EVAL
        whenever(mockNpgSessionsRedis.associateTransaction(any(), eq("tx-001")))
            .thenReturn(
                Uni.createFrom()
                    .item(
                        it.pagopa.ecommerce.payment.methods.infrastructure.NpgSessionsRedisWrapper
                            .AssociateResult(
                                it.pagopa.ecommerce.payment.methods.infrastructure
                                    .NpgSessionsRedisWrapper
                                    .AssociateOutcome
                                    .NOT_FOUND,
                                null,
                            )
                    )
            )

        assertThrows<it.pagopa.ecommerce.payment.methods.exception.OrderIdNotFoundException> {
            service
                .updateSession("pm-001", testOrderId, patchRequest, "CHECKOUT")
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw OrderIdNotFoundException when session not found in findById`() {
        val patchRequest = PatchSessionRequest().apply { transactionId = "tx-001" }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId)).thenReturn(Uni.createFrom().nullItem())

        assertThrows<it.pagopa.ecommerce.payment.methods.exception.OrderIdNotFoundException> {
            service
                .updateSession("pm-001", testOrderId, patchRequest, "CHECKOUT")
                .await()
                .indefinitely()
        }

        // Ensure associateTransaction is never called if findById is empty
        verify(mockNpgSessionsRedis, times(0)).associateTransaction(any(), any())
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when payment method does not exist for updateSession`() {
        val patchRequest = PatchSessionRequest().apply { transactionId = "tx-001" }

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(
                Uni.createFrom().failure(PaymentMethodNotFoundException("Payment method not found"))
            )

        assertThrows<PaymentMethodNotFoundException> {
            service
                .updateSession("pm-001", testOrderId, patchRequest, "CHECKOUT")
                .await()
                .indefinitely()
        }

        verify(mockNpgSessionsRedis, times(0)).findById(any())
    }

    // --- getTransactionIdForSession tests ---

    @Test
    fun `should return transactionId when session is valid and token matches`() {
        val sessionWithTransaction = testSessionDocument.copy(transactionId = "tx-001")

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(sessionWithTransaction))

        val result =
            service
                .getTransactionIdForSession("pm-001", testOrderId, "npg-sec-token", "CHECKOUT")
                .await()
                .indefinitely()

        assertEquals("tx-001", result)
    }

    @Test
    fun `should throw InvalidSessionException when session has no transactionId`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(testSessionDocument))

        assertThrows<it.pagopa.ecommerce.payment.methods.exception.InvalidSessionException> {
            service
                .getTransactionIdForSession("pm-001", testOrderId, "npg-sec-token", "CHECKOUT")
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw MismatchedSecurityTokenException when token does not match`() {
        val sessionWithTransaction = testSessionDocument.copy(transactionId = "tx-001")

        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId))
            .thenReturn(Uni.createFrom().item(sessionWithTransaction))

        assertThrows<
            it.pagopa.ecommerce.payment.methods.exception.MismatchedSecurityTokenException
        > {
            service
                .getTransactionIdForSession("pm-001", testOrderId, "wrong-token", "CHECKOUT")
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw OrderIdNotFoundException when session not found for getTransactionId`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(Uni.createFrom().item(buildAfmPaymentMethodResponse()))
        whenever(mockNpgSessionsRedis.findById(testOrderId)).thenReturn(Uni.createFrom().nullItem())

        assertThrows<it.pagopa.ecommerce.payment.methods.exception.OrderIdNotFoundException> {
            service
                .getTransactionIdForSession("pm-001", testOrderId, "npg-sec-token", "CHECKOUT")
                .await()
                .indefinitely()
        }
    }

    @Test
    fun `should throw PaymentMethodNotFoundException when payment method does not exist for getTransactionId`() {
        whenever(mockClient.getPaymentMethod(any(), any(), any()))
            .thenReturn(
                Uni.createFrom().failure(PaymentMethodNotFoundException("Payment method not found"))
            )

        assertThrows<PaymentMethodNotFoundException> {
            service
                .getTransactionIdForSession("pm-001", testOrderId, "npg-sec-token", "CHECKOUT")
                .await()
                .indefinitely()
        }

        verify(mockNpgSessionsRedis, times(0)).findById(any())
    }
}
