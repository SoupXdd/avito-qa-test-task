package qa.api;

import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static qa.api.AuthClient.createSeller;
import static qa.api.AvitoRequests.requestAs;
import static qa.api.CreateItemRequest.testItem;
import static qa.api.ItemClient.deleteItem;
import static qa.api.ItemClient.getItem;
import static qa.api.ItemClient.getSellerItems;
import static qa.api.ItemClient.itemIdFromStatus;
import static qa.api.ItemClient.postItem;

@ExtendWith(ApiFailureAttachment.class)
class ItemOwnershipTest {

    @Test
    void shouldRejectCreationWithAnotherSellersId() {
        SellerSession first = createSeller();
        SellerSession second = createSeller();
        assertNotEquals(first.id(), second.id());
        CreateItemRequest item = testItem(second, "QA owner mismatch " + UUID.randomUUID());

        try (ItemCleanup firstCleanup = cleanupFor(first);
             ItemCleanup secondCleanup = cleanupFor(second)) {
            firstCleanup.findByNameOnClose(item.name());
            secondCleanup.findByNameOnClose(item.name());

            ValidatableResponse response = postItem(requestAs(first), item);
            assertAll("API-11 rejects mismatched seller ID without creating an item",
                    () -> response.statusCode(400),
                    () -> assertEquals(List.of(), firstCleanup.readSellerItems(), "First seller's items"),
                    () -> assertEquals(List.of(), secondCleanup.readSellerItems(), "Second seller's items"));
        }
    }

    @Test
    void shouldKeepTokenOwnerWhenUserIdHeaderDisagrees() {
        SellerSession first = createSeller();
        SellerSession second = createSeller();
        assertNotEquals(first.id(), second.id());
        CreateItemRequest item = testItem(first, "QA owner header " + UUID.randomUUID());

        try (ItemCleanup firstCleanup = cleanupFor(first);
             ItemCleanup secondCleanup = cleanupFor(second)) {
            firstCleanup.findByNameOnClose(item.name());
            secondCleanup.findByNameOnClose(item.name());

            ValidatableResponse response = postItem(requestAs(first).header("X-UserId", second.id()), item);
            int status = response.extract().statusCode();
            if (status == 200) {
                String itemId = itemIdFromStatus(response.extract().path("status"));
                getItem(requestAs(first), itemId).statusCode(200)
                        .body("size()", equalTo(1))
                        .body("[0].id", equalTo(itemId))
                        .body("[0].sellerId", equalTo(first.id()))
                        .body("[0].name", equalTo(item.name()))
                        .body("[0].price", equalTo(item.price()))
                        .body("[0].statistics.likes", equalTo(item.statistics().likes()))
                        .body("[0].statistics.viewCount", equalTo(item.statistics().viewCount()))
                        .body("[0].statistics.contacts", equalTo(item.statistics().contacts()));
                assertAll("API-12 keeps the item with the authenticated seller",
                        () -> assertEquals(List.of(itemId), firstCleanup.readSellerItems().stream()
                                .map(saved -> saved.get("id")).toList()),
                        () -> assertEquals(List.of(), secondCleanup.readSellerItems(), "Second seller's items"));
            } else {
                assertAll("API-12 rejects the header without creating an item",
                        () -> assertTrue(List.of(400, 401, 403).contains(status),
                                () -> "Expected creation or a validation/access error, received HTTP " + status),
                        () -> assertEquals(List.of(), firstCleanup.readSellerItems(), "First seller's items"),
                        () -> assertEquals(List.of(), secondCleanup.readSellerItems(), "Second seller's items"));
            }
        }
    }

    private ItemCleanup cleanupFor(SellerSession seller) {
        return new ItemCleanup(seller.id(),
                () -> getSellerItems(requestAs(seller), seller.id()).statusCode(200)
                        .extract().jsonPath().getList("$"),
                id -> deleteItem(requestAs(seller), id.toString()).statusCode(200));
    }
}
